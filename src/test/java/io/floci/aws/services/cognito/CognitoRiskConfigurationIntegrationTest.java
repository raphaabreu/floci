package io.floci.aws.services.cognito;

import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import tools.jackson.databind.JsonNode;

import static io.floci.aws.services.cognito.CognitoRestAssuredUtils.cognitoAction;
import static io.floci.aws.services.cognito.CognitoRestAssuredUtils.cognitoJson;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SetRiskConfiguration and DescribeRiskConfiguration at pool and app-client scope, including the
 * clear a delete issues by sending no configuration.
 */
@QuarkusTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CognitoRiskConfigurationIntegrationTest {

    private static String poolId;
    private static String clientId;

    @BeforeAll
    static void configureRestAssured() {
        RestAssuredJsonUtils.configureAwsContentTypes();
    }

    @Test
    @Order(1)
    void createPoolAndClient() throws Exception {
        JsonNode pool = cognitoJson("CreateUserPool", """
                {"PoolName":"RiskConfigurationTestPool"}
                """);
        poolId = pool.path("UserPool").path("Id").asString();
        assertFalse(poolId.isEmpty(), "pool id");
        JsonNode client = cognitoJson("CreateUserPoolClient", """
                {"UserPoolId":"%s","ClientName":"risk-client"}
                """.formatted(poolId));
        clientId = client.path("UserPoolClient").path("ClientId").asString();
        assertFalse(clientId.isEmpty(), "client id");
    }

    @Test
    @Order(2)
    void setThenDescribeAtPoolScope() throws Exception {
        JsonNode set = cognitoJson("SetRiskConfiguration", """
                {
                    "UserPoolId":"%s",
                    "CompromisedCredentialsRiskConfiguration":{
                        "EventFilter":["SIGN_IN","PASSWORD_CHANGE"],
                        "Actions":{"EventAction":"BLOCK"}
                    },
                    "AccountTakeoverRiskConfiguration":{
                        "Actions":{
                            "LowAction":{"Notify":false,"EventAction":"NO_ACTION"},
                            "MediumAction":{"Notify":false,"EventAction":"NO_ACTION"},
                            "HighAction":{"Notify":true,"EventAction":"BLOCK"}
                        }
                    }
                }
                """.formatted(poolId));
        JsonNode setConfiguration = set.path("RiskConfiguration");
        assertEquals(poolId, setConfiguration.path("UserPoolId").asString());
        assertTrue(setConfiguration.path("ClientId").isMissingNode(), "pool scope reports no ClientId");
        assertEquals("BLOCK", setConfiguration.path("CompromisedCredentialsRiskConfiguration")
                .path("Actions").path("EventAction").asString());
        assertEquals("BLOCK", setConfiguration.path("AccountTakeoverRiskConfiguration")
                .path("Actions").path("HighAction").path("EventAction").asString());
        assertTrue(setConfiguration.path("LastModifiedDate").isNumber(),
                "LastModifiedDate is epoch seconds");
        assertTrue(setConfiguration.path("LastModifiedDate").asLong() > 0);

        JsonNode described = cognitoJson("DescribeRiskConfiguration", """
                {"UserPoolId":"%s"}
                """.formatted(poolId)).path("RiskConfiguration");
        assertEquals(poolId, described.path("UserPoolId").asString());
        assertEquals("SIGN_IN", described.path("CompromisedCredentialsRiskConfiguration")
                .path("EventFilter").get(0).asString());
        assertEquals("BLOCK", described.path("AccountTakeoverRiskConfiguration")
                .path("Actions").path("HighAction").path("EventAction").asString());
        assertTrue(described.path("AccountTakeoverRiskConfiguration").path("Actions")
                .path("HighAction").path("Notify").asBoolean());
        assertTrue(described.path("RiskExceptionConfiguration").isMissingNode(),
                "a configuration that was not set is omitted");
    }

    @Test
    @Order(3)
    void setThenDescribeAtClientScopeWithoutTouchingThePoolScope() throws Exception {
        cognitoJson("SetRiskConfiguration", """
                {
                    "UserPoolId":"%s",
                    "ClientId":"%s",
                    "RiskExceptionConfiguration":{"BlockedIPRangeList":["203.0.113.0/24"]}
                }
                """.formatted(poolId, clientId));

        JsonNode described = cognitoJson("DescribeRiskConfiguration", """
                {"UserPoolId":"%s","ClientId":"%s"}
                """.formatted(poolId, clientId)).path("RiskConfiguration");
        assertEquals(clientId, described.path("ClientId").asString());
        assertEquals("203.0.113.0/24", described.path("RiskExceptionConfiguration")
                .path("BlockedIPRangeList").get(0).asString());
        assertTrue(described.path("CompromisedCredentialsRiskConfiguration").isMissingNode(),
                "the client scope holds only its own configuration");

        JsonNode poolScope = cognitoJson("DescribeRiskConfiguration", """
                {"UserPoolId":"%s"}
                """.formatted(poolId)).path("RiskConfiguration");
        assertEquals("BLOCK", poolScope.path("CompromisedCredentialsRiskConfiguration")
                .path("Actions").path("EventAction").asString());
    }

    @Test
    @Order(4)
    void setWithNoConfigurationClearsTheScope() throws Exception {
        cognitoJson("SetRiskConfiguration", """
                {
                    "UserPoolId":"%s",
                    "ClientId":"%s",
                    "RiskExceptionConfiguration":{"BlockedIPRangeList":["203.0.113.0/24"]},
                    "CompromisedCredentialsRiskConfiguration":{"Actions":{"EventAction":"NO_ACTION"}}
                }
                """.formatted(poolId, clientId));

        JsonNode clearedClient = cognitoJson("SetRiskConfiguration", """
                {"UserPoolId":"%s","ClientId":"%s"}
                """.formatted(poolId, clientId)).path("RiskConfiguration");
        assertEquals(poolId, clearedClient.path("UserPoolId").asString());
        assertEquals(clientId, clearedClient.path("ClientId").asString());
        assertTrue(clearedClient.path("RiskExceptionConfiguration").isMissingNode());

        JsonNode describedClient = cognitoJson("DescribeRiskConfiguration", """
                {"UserPoolId":"%s","ClientId":"%s"}
                """.formatted(poolId, clientId)).path("RiskConfiguration");
        assertEquals(poolId, describedClient.path("UserPoolId").asString());
        assertEquals(clientId, describedClient.path("ClientId").asString());
        assertTrue(describedClient.path("CompromisedCredentialsRiskConfiguration").isMissingNode());
        assertTrue(describedClient.path("RiskExceptionConfiguration").isMissingNode());
        assertTrue(describedClient.path("LastModifiedDate").isMissingNode(),
                "a cleared scope reports only its ids");

        cognitoJson("SetRiskConfiguration", """
                {"UserPoolId":"%s"}
                """.formatted(poolId));
        JsonNode clearedPool = cognitoJson("DescribeRiskConfiguration", """
                {"UserPoolId":"%s"}
                """.formatted(poolId)).path("RiskConfiguration");
        assertEquals(poolId, clearedPool.path("UserPoolId").asString());
        assertTrue(clearedPool.path("CompromisedCredentialsRiskConfiguration").isMissingNode());
        assertTrue(clearedPool.path("AccountTakeoverRiskConfiguration").isMissingNode());
        assertTrue(clearedPool.path("LastModifiedDate").isMissingNode());
    }

    @Test
    @Order(5)
    void unknownPoolOrClientIsResourceNotFound() {
        cognitoAction("SetRiskConfiguration", """
                {"UserPoolId":"ap-southeast-1_nosuchpool",
                 "CompromisedCredentialsRiskConfiguration":{"Actions":{"EventAction":"BLOCK"}}}
                """)
                .then().statusCode(400)
                .body("__type", equalTo("ResourceNotFoundException"));
        cognitoAction("DescribeRiskConfiguration", """
                {"UserPoolId":"ap-southeast-1_nosuchpool"}
                """)
                .then().statusCode(400)
                .body("__type", equalTo("ResourceNotFoundException"));
        cognitoAction("SetRiskConfiguration", """
                {"UserPoolId":"%s","ClientId":"nosuchclient"}
                """.formatted(poolId))
                .then().statusCode(400)
                .body("__type", equalTo("ResourceNotFoundException"));
    }

    @Test
    @Order(6)
    void invalidEventActionIsInvalidParameter() {
        cognitoAction("SetRiskConfiguration", """
                {"UserPoolId":"%s",
                 "CompromisedCredentialsRiskConfiguration":{"Actions":{"EventAction":"IGNORE"}}}
                """.formatted(poolId))
                .then().statusCode(400)
                .body("__type", equalTo("InvalidParameterException"))
                .body("message", containsString("Member must satisfy enum value set: [BLOCK, NO_ACTION]"));
    }

    @Test
    @Order(7)
    void cleanup_deletePool() {
        cognitoAction("DeleteUserPool", """
                {"UserPoolId":"%s"}
                """.formatted(poolId))
                .then().statusCode(200);
    }
}

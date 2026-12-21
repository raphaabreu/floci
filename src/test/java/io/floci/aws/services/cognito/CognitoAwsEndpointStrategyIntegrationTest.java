package io.floci.aws.services.cognito;

import com.sun.net.httpserver.HttpServer;
import io.floci.aws.services.cognito.CognitoIssuerRoundTrip.SignedInPool;
import io.floci.aws.testing.ContainerBackedEc2Profile;
import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code floci.services.cognito.endpoint-strategy=aws}: user pool issuers take the AWS form. The setting
 * comes from {@link ContainerBackedEc2Profile}.
 */
@QuarkusTest
@TestProfile(ContainerBackedEc2Profile.class)
class CognitoAwsEndpointStrategyIntegrationTest {

    @Inject
    CognitoService cognitoService;

    @BeforeAll
    static void configureRestAssured() {
        RestAssuredJsonUtils.configureAwsContentTypes();
    }

    @ParameterizedTest
    @CsvSource({
            "us-east-1, https://cognito-idp.us-east-1.amazonaws.com",
            "eu-west-2, https://cognito-idp.eu-west-2.amazonaws.com",
            "cn-north-1, https://cognito-idp.cn-north-1.amazonaws.com.cn"
    })
    void poolIssuesAndRecognisesTokensOfItsOwnRegionsHost(String region, String issuerBase) throws Exception {
        SignedInPool pool = CognitoIssuerRoundTrip.signIn(region, issuerBase);
        try {
            assertEquals(Optional.of(pool.poolId()), cognitoService.verifiedIssuingPoolId(pool.idToken()));
            assertEquals(Optional.of(pool.poolId()), cognitoService.verifiedIssuingPoolId(pool.accessToken()));
        } finally {
            CognitoIssuerRoundTrip.delete(region, pool);
        }
    }

    @Test
    void httpApiJwtAuthorizerOnTheAwsIssuerTakesThePoolsTokensAlone() throws Exception {
        SignedInPool pool = CognitoIssuerRoundTrip.signIn("us-east-1", "https://cognito-idp.us-east-1.amazonaws.com");
        SignedInPool other = CognitoIssuerRoundTrip.signIn("us-east-1", "https://cognito-idp.us-east-1.amazonaws.com");
        HttpServer backend = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        backend.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        backend.start();
        String apiId = create("/v2/apis", """
                {"name": "aws-issuer-api", "protocolType": "HTTP"}
                """, "apiId");
        try {
            String api = "/v2/apis/" + apiId;
            create(api + "/stages", """
                    {"stageName": "test"}
                    """, "stageName");
            String integrationId = create(api + "/integrations", """
                    {"integrationType": "HTTP_PROXY", "integrationMethod": "GET", "payloadFormatVersion": "1.0",
                     "integrationUri": "http://127.0.0.1:%d"}
                    """.formatted(backend.getAddress().getPort()), "integrationId");
            String authorizerId = create(api + "/authorizers", """
                    {"name": "pool", "authorizerType": "JWT", "identitySource": ["$request.header.Authorization"],
                     "jwtConfiguration": {"issuer": "%s", "audience": ["%s"]}}
                    """.formatted(pool.issuer(), pool.clientId()), "authorizerId");
            create(api + "/routes", """
                    {"routeKey": "GET /hello", "authorizationType": "JWT", "authorizerId": "%s",
                     "target": "integrations/%s"}
                    """.formatted(authorizerId, integrationId), "routeId");

            assertEquals(200, callWith(apiId, pool.idToken()));
            assertEquals(200, callWith(apiId, pool.accessToken()));
            assertEquals(401, callWith(apiId, other.idToken()));
        } finally {
            given().when().delete("/v2/apis/" + apiId).then().statusCode(204);
            backend.stop(0);
            CognitoIssuerRoundTrip.delete("us-east-1", pool);
            CognitoIssuerRoundTrip.delete("us-east-1", other);
        }
    }

    private static int callWith(String apiId, String token) {
        return given()
            .header("Authorization", "Bearer " + token)
        .when()
            .get("/execute-api/" + apiId + "/test/hello")
            .statusCode();
    }

    private static String create(String path, String body, String idField) {
        return given()
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .post(path)
        .then()
            .statusCode(201)
            .extract().path(idField);
    }
}

package io.floci.aws.services.cognito;

import io.floci.aws.core.common.JacksonConfig;
import io.floci.aws.core.common.PublicKeys;
import io.floci.aws.testing.PartitionMatrix;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.util.Base64;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issuer round trips shared by the endpoint strategy tests: a signed-in user's ID and access tokens and the
 * pool's discovery document all name {@code issuerBase} plus the pool id, and both tokens verify with the key
 * served where the discovery document points.
 */
final class CognitoIssuerRoundTrip {

    private static final ObjectMapper MAPPER = JacksonConfig.jsonMapper();
    private static final String PASSWORD = "Perm1234!";

    private CognitoIssuerRoundTrip() {
    }

    record SignedInPool(String poolId, String clientId, String issuer, String idToken, String accessToken) {}

    static SignedInPool signIn(String region, String issuerBase) throws Exception {
        String poolId = action(region, "CreateUserPool", """
                {"PoolName": "issuer-pool"}
                """).path("UserPool").path("Id").asString();
        String clientId = action(region, "CreateUserPoolClient", """
                {"UserPoolId": "%s", "ClientName": "issuer-client",
                 "ExplicitAuthFlows": ["ALLOW_USER_PASSWORD_AUTH", "ALLOW_REFRESH_TOKEN_AUTH"]}
                """.formatted(poolId)).path("UserPoolClient").path("ClientId").asString();
        action(region, "AdminCreateUser", """
                {"UserPoolId": "%s", "Username": "alice", "MessageAction": "SUPPRESS"}
                """.formatted(poolId));
        action(region, "AdminSetUserPassword", """
                {"UserPoolId": "%s", "Username": "alice", "Password": "%s", "Permanent": true}
                """.formatted(poolId, PASSWORD));
        JsonNode tokens = action(region, "InitiateAuth", """
                {"ClientId": "%s", "AuthFlow": "USER_PASSWORD_AUTH",
                 "AuthParameters": {"USERNAME": "alice", "PASSWORD": "%s"}}
                """.formatted(clientId, PASSWORD)).path("AuthenticationResult");
        SignedInPool pool = new SignedInPool(poolId, clientId, issuerBase + "/" + poolId,
                tokens.path("IdToken").asString(), tokens.path("AccessToken").asString());

        assertTokensVerifyThroughDiscovery(pool);
        return pool;
    }

    static void delete(String region, SignedInPool pool) {
        given()
            .header("Authorization", PartitionMatrix.sigV4Auth(region, "cognito-idp"))
            .header("X-Amz-Target", "AWSCognitoIdentityProviderService.DeleteUserPool")
            .contentType("application/x-amz-json-1.1")
            .body("{\"UserPoolId\": \"" + pool.poolId() + "\"}")
        .when()
            .post("/")
        .then()
            .statusCode(200);
    }

    private static void assertTokensVerifyThroughDiscovery(SignedInPool pool) throws Exception {
        JsonNode discovery = get("/" + pool.poolId() + "/.well-known/openid-configuration");
        assertEquals(pool.issuer(), discovery.path("issuer").asString());
        String jwksUri = discovery.path("jwks_uri").asString();
        assertEquals(pool.issuer() + "/.well-known/jwks.json", jwksUri);

        // The test instance listens on a port of its own, so the advertised document is read by its path.
        String issuerBase = pool.issuer().substring(0, pool.issuer().lastIndexOf('/'));
        JsonNode key = get(jwksUri.substring(issuerBase.length())).path("keys").path(0);
        for (String token : new String[] {pool.idToken(), pool.accessToken()}) {
            String[] parts = token.split("\\.");
            assertEquals(pool.issuer(), decode(parts[1]).path("iss").asString());
            assertEquals(key.path("kid").asString(), decode(parts[0]).path("kid").asString());
            assertTrue(signatureVerifies(parts, key));
        }
    }

    private static boolean signatureVerifies(String[] parts, JsonNode key) throws Exception {
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(PublicKeys.rsa(unsigned(key.path("n")), unsigned(key.path("e"))));
        signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
        return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
    }

    private static BigInteger unsigned(JsonNode value) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(value.asString()));
    }

    private static JsonNode decode(String segment) {
        return MAPPER.readTree(Base64.getUrlDecoder().decode(segment));
    }

    private static JsonNode get(String path) {
        return MAPPER.readTree(given().when().get(path).then().statusCode(200).extract().asString());
    }

    private static JsonNode action(String region, String action, String body) {
        return MAPPER.readTree(given()
            .header("Authorization", PartitionMatrix.sigV4Auth(region, "cognito-idp"))
            .header("X-Amz-Target", "AWSCognitoIdentityProviderService." + action)
            .contentType("application/x-amz-json-1.1")
            .body(body)
        .when()
            .post("/")
        .then()
            .statusCode(200)
            .extract().asString());
    }
}

package io.floci.aws.services.cognito;

import io.floci.aws.services.cognito.CognitoIssuerRoundTrip.SignedInPool;
import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The default {@code floci.services.cognito.endpoint-strategy=floci}: issuers are under the base URL. */
@QuarkusTest
class CognitoEndpointStrategyIntegrationTest {

    @Inject
    CognitoService cognitoService;

    @BeforeAll
    static void configureRestAssured() {
        RestAssuredJsonUtils.configureAwsContentTypes();
    }

    @Test
    void poolIssuesAndRecognisesTokensUnderTheBaseUrl() throws Exception {
        SignedInPool pool = CognitoIssuerRoundTrip.signIn("us-east-1", "http://localhost:4566");
        try {
            assertEquals(Optional.of(pool.poolId()), cognitoService.verifiedIssuingPoolId(pool.idToken()));
            assertEquals(Optional.of(pool.poolId()), cognitoService.verifiedIssuingPoolId(pool.accessToken()));
        } finally {
            CognitoIssuerRoundTrip.delete("us-east-1", pool);
        }
    }
}

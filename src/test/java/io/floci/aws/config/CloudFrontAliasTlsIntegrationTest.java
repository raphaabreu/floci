package io.floci.aws.config;

import io.floci.aws.core.common.XmlParser;
import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLHandshakeException;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static io.floci.aws.config.TlsTestSupport.dnsSans;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End to end, with TLS on and the real certificate manager: a distribution is created, updated and
 * given an associated alias over the wire, and a client that trusts the local CA, sends each alias
 * as SNI and verifies the server's identity for it completes the handshake. The fixture leaf carries
 * no 127.0.0.1 SAN and the socket connects by IP, so the SNI name is the only one the identity check
 * can match.
 */
@QuarkusTest
@TestProfile(SelfSignedTlsProfile.class)
class CloudFrontAliasTlsIntegrationTest {

    static final String CREATE_ALIAS = "cdn.cloudfront-alias-it.localhost.floci.io";
    static final String UPDATE_ALIAS = "updated.cloudfront-alias-it.localhost.floci.io";
    static final String ASSOCIATE_ALIAS = "associated.cloudfront-alias-it.localhost.floci.io";
    private static final List<String> ALIASES = List.of(CREATE_ALIAS, UPDATE_ALIAS, ASSOCIATE_ALIAS);

    @ConfigProperty(name = "quarkus.http.test-ssl-port", defaultValue = "0")
    int sslPort;

    @Inject
    TlsCertificateManager certificateManager;

    @BeforeAll
    static void configureRestAssured() {
        RestAssuredJsonUtils.configureAwsContentTypes();
    }

    @Test
    void distributionAliasesAreServedUnderTheGeneratedCertificateAsSoonAsTheyAreGiven() throws Exception {
        for (String alias : ALIASES) {
            assertFalse(certificateManager.serves(alias), "precondition: the boot certificate does not cover " + alias);
            assertThrows(SSLHandshakeException.class, () -> TlsTestSupport.handshake(sslPort, alias, true),
                    "precondition: a client verifying " + alias + " rejects the boot certificate");
        }
        try {
            ValidatableResponse created = given().contentType(ContentType.XML)
                    .body(configBody(aliases(CREATE_ALIAS)))
                    .when().post("/2020-05-31/distribution")
                    .then().statusCode(201);
            String id = XmlParser.extractFirst(created.extract().asString(), "Id", null);
            assertServed(CREATE_ALIAS);

            given().contentType(ContentType.XML).header("If-Match", created.extract().header("ETag"))
                    .body(configBody(aliases(CREATE_ALIAS, UPDATE_ALIAS)))
                    .when().put("/2020-05-31/distribution/" + id + "/config")
                    .then().statusCode(200);
            assertServed(UPDATE_ALIAS);

            given().queryParam("Alias", ASSOCIATE_ALIAS)
                    .when().put("/2020-05-31/distribution/" + id + "/associate-alias")
                    .then().statusCode(200);
            assertServed(ASSOCIATE_ALIAS);
        } finally {
            given().when().post("/_floci/state/reset").then().statusCode(200);
        }
        for (String alias : ALIASES) {
            assertFalse(certificateManager.serves(alias), "reset drops " + alias);
        }
    }

    private void assertServed(String alias) throws Exception {
        assertTrue(certificateManager.knownHostnames().contains(alias),
                alias + " not in " + certificateManager.knownHostnames());
        assertTrue(certificateManager.serves(alias), alias + " not served");
        assertTrue(dnsSans(TlsTestSupport.handshake(sslPort, alias, true)).contains(alias),
                alias + " not in the leaf presented");
    }

    private static String configBody(String aliasesXml) {
        return """
                <DistributionConfig xmlns="http://cloudfront.amazonaws.com/doc/2020-05-31/">
                  <CallerReference>cloudfront-alias-tls-it-%s</CallerReference>
                  <Enabled>true</Enabled>
                  <Comment>cloudfront-alias-tls-it</Comment>
                  %s
                  <Origins><Quantity>1</Quantity><Items><Origin>
                    <Id>origin1</Id><DomainName>example.com</DomainName>
                    <CustomOriginConfig><HTTPPort>80</HTTPPort><HTTPSPort>443</HTTPSPort>
                      <OriginProtocolPolicy>http-only</OriginProtocolPolicy></CustomOriginConfig>
                  </Origin></Items></Origins>
                  <DefaultCacheBehavior>
                    <TargetOriginId>origin1</TargetOriginId>
                    <ViewerProtocolPolicy>allow-all</ViewerProtocolPolicy>
                  </DefaultCacheBehavior>
                </DistributionConfig>
                """.formatted(System.nanoTime(), aliasesXml);
    }

    private static String aliases(String... names) {
        return "<Aliases><Quantity>" + names.length + "</Quantity><Items>"
                + Arrays.stream(names).map(name -> "<CNAME>" + name + "</CNAME>").collect(Collectors.joining())
                + "</Items></Aliases>";
    }
}

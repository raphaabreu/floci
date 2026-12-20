package io.floci.aws.services.ecs;

import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

/**
 * RegisterTaskDefinition and RunTask under floci.docker.restricted-container-policy, with the per-service
 * allow switches on to show the policy overrides them.
 */
@QuarkusTest
@TestProfile(EcsRestrictedContainerPolicyIntegrationTest.RestrictedProfile.class)
class EcsRestrictedContainerPolicyIntegrationTest {

    private static final String TARGET = "AmazonEC2ContainerServiceV20141113.";
    private static final String CT = "application/x-amz-json-1.1";
    private static final Path ROOT = Path.of("target", "restricted-container-policy-hosts").toAbsolutePath();
    private static final String POLICY = "is refused under floci.docker.restricted-container-policy";

    public static final class RestrictedProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("floci.docker.restricted-container-policy", "true",
                    "floci.services.ecs.host-volume-roots", ROOT.toString(),
                    "floci.services.ecs.allow-unsafe-host-volumes", "true",
                    "floci.services.ecs.allow-privileged-containers", "true");
        }
    }

    @BeforeAll
    static void configure() throws IOException {
        RestAssuredJsonUtils.configureAwsContentTypes();
        Files.createDirectories(ROOT);
    }

    private static Response call(String action, String body, int expectedStatus) {
        return given().contentType(CT).header("X-Amz-Target", TARGET + action)
                .body(body)
                .when().post("/")
                .then().statusCode(expectedStatus)
                .extract().response();
    }

    private static String taskDefinition(String family, String networkMode, String container, String volumes) {
        return "{\"family\":\"" + family + "\",\"requiresCompatibilities\":[\"EC2\"],"
                + "\"networkMode\":\"" + networkMode + "\",\"memory\":\"512\","
                + "\"containerDefinitions\":[{\"name\":\"app\",\"image\":\"busybox:stable\"" + container + "}],"
                + "\"volumes\":[" + volumes + "]}";
    }

    @Test
    void aPrivilegedTaskDefinitionIsRefused() {
        call("RegisterTaskDefinition", taskDefinition("restricted-privileged", "bridge",
                ",\"privileged\":true", ""), 400).then()
                .body("__type", containsString("ClientException"))
                .body("message", equalTo("privileged on container app " + POLICY
                        + " (FLOCI_DOCKER_RESTRICTED_CONTAINER_POLICY)."));
    }

    @Test
    void aHostNetworkTaskDefinitionIsRefused() {
        call("RegisterTaskDefinition", taskDefinition("restricted-host-network", "host", "", ""), 400).then()
                .body("__type", containsString("ClientException"))
                .body("message", containsString("networkMode host " + POLICY));
    }

    @Test
    void aHostVolumeThroughASymbolicLinkUnderTheRootIsRefused() throws IOException {
        Path link = ROOT.resolve("link-to-home");
        Files.deleteIfExists(link);
        Files.createSymbolicLink(link, Path.of("/floci-restricted-policy-target-on-the-docker-host"));
        String volume = "{\"name\":\"home\",\"host\":{\"sourcePath\":\"" + link + "\"}}";

        call("RegisterTaskDefinition", taskDefinition("restricted-symlink", "bridge",
                ",\"mountPoints\":[{\"sourceVolume\":\"home\",\"containerPath\":\"/data\"}]", volume), 400).then()
                .body("__type", containsString("InvalidParameterException"))
                .body("message", containsString("through the symbolic link " + link));
    }

    @Test
    void anOrdinaryTaskWithAHostVolumeUnderTheRootRegistersAndIsPlaced() {
        String scratch = ROOT.resolve("runner-scratch").toString();
        String volume = "{\"name\":\"scratch\",\"host\":{\"sourcePath\":\"" + scratch + "\"}}";
        call("RegisterTaskDefinition", taskDefinition("restricted-ordinary", "bridge",
                ",\"user\":\"1000\",\"mountPoints\":[{\"sourceVolume\":\"scratch\",\"containerPath\":\"/scratch\"}]",
                volume), 200).then()
                .body("taskDefinition.volumes[0].host.sourcePath", equalTo(scratch));
        call("CreateCluster", "{\"clusterName\":\"restricted-cluster\"}", 200);

        call("RunTask", "{\"cluster\":\"restricted-cluster\",\"taskDefinition\":\"restricted-ordinary\"}", 200)
                .then()
                .body("tasks", hasSize(1))
                .body("failures", hasSize(0));
    }
}

package io.floci.aws.services.ecs.container;

import io.floci.aws.config.EmulatorConfig;
import io.floci.aws.core.common.AwsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HostVolumePolicyRestrictedTest {

    @TempDir
    Path tempDir;

    private Path root;
    private EmulatorConfig config;
    private HostVolumePolicy policy;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectories(tempDir.resolve("hosts"));
        config = mock(EmulatorConfig.class, RETURNS_DEEP_STUBS);
        when(config.docker().restrictedContainerPolicy()).thenReturn(true);
        when(config.services().ecs().hostVolumeRoots()).thenReturn(Optional.of(List.of(root.toString())));
        when(config.services().ecs().allowUnsafeHostVolumes()).thenReturn(true);
        policy = new HostVolumePolicy(config);
    }

    @Test
    void aDirectoryUnderTheRootIsAllowed() throws IOException {
        Path scratch = Files.createDirectories(root.resolve("runner-scratch"));

        assertDoesNotThrow(() -> policy.validate(scratch.toString()));
    }

    @Test
    void aPathUnderTheRootThatDoesNotExistYetIsAllowed() {
        assertDoesNotThrow(() -> policy.validate(root.resolve("sessions/new").toString()));
    }

    @Test
    void aPathOutsideTheRootIsRefusedEvenWithUnsafeHostVolumesAllowed() throws IOException {
        Path outside = Files.createDirectories(tempDir.resolve("outside"));

        AwsException failure = assertThrows(AwsException.class, () -> policy.validate(outside.toString()));

        assertEquals("InvalidParameterException", failure.getErrorCode());
        assertEquals("volumes[].host.sourcePath outside floci.services.ecs.host-volume-roots (" + outside
                + ") is refused under floci.docker.restricted-container-policy"
                + " (FLOCI_DOCKER_RESTRICTED_CONTAINER_POLICY).", failure.getMessage());
    }

    /** The link's target exists only where Docker resolves it, as a home directory a VM shares. */
    @Test
    void aSymbolicLinkUnderTheRootIsRefusedEvenWhenItsTargetIsNotVisibleHere() throws IOException {
        Path link = Files.createSymbolicLink(root.resolve("home"), tempDir.resolve("only-on-the-docker-host"));

        AwsException failure = assertThrows(AwsException.class, () -> policy.validate(link.toString()));

        assertEquals("InvalidParameterException", failure.getErrorCode());
        assertTrue(failure.getMessage().contains("through the symbolic link " + link), failure.getMessage());
    }

    @Test
    void aSymbolicLinkInTheMiddleOfThePathIsRefused() throws IOException {
        Path target = Files.createDirectories(tempDir.resolve("elsewhere"));
        Path link = Files.createSymbolicLink(root.resolve("scratch"), target);

        AwsException failure = assertThrows(AwsException.class,
                () -> policy.validate(link.resolve("session/data").toString(), HostVolumePolicy.DEVICE_HOST_PATH));

        assertTrue(failure.getMessage().startsWith(HostVolumePolicy.DEVICE_HOST_PATH + " through the symbolic link "
                + link), failure.getMessage());
    }

    @Test
    void aRootFlociCannotSeeIsRefused() {
        Path unseen = tempDir.resolve("not-mounted");
        when(config.services().ecs().hostVolumeRoots()).thenReturn(Optional.of(List.of(unseen.toString())));

        AwsException failure = assertThrows(AwsException.class,
                () -> policy.validate(unseen.resolve("scratch").toString()));

        assertEquals("InvalidParameterException", failure.getErrorCode());
        assertEquals("volumes[].host.sourcePath under " + unseen
                + " (a host-volume root Floci cannot see at that path) is refused under"
                + " floci.docker.restricted-container-policy (FLOCI_DOCKER_RESTRICTED_CONTAINER_POLICY).",
                failure.getMessage());
    }
}

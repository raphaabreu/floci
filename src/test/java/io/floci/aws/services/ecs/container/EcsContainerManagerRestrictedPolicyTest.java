package io.floci.aws.services.ecs.container;

import io.floci.aws.config.EmulatorConfig;
import io.floci.aws.core.common.AwsException;
import io.floci.aws.core.common.RegionResolver;
import io.floci.aws.core.common.docker.ContainerBuilder;
import io.floci.aws.core.common.docker.ContainerLifecycleManager;
import io.floci.aws.core.common.docker.ContainerLogStreamer;
import io.floci.aws.services.common.container.LaunchedContainerAwsEnv;
import io.floci.aws.services.ecr.registry.EcrRegistryManager;
import io.floci.aws.services.ecs.model.ContainerDefinition;
import io.floci.aws.services.ecs.model.EcsTask;
import io.floci.aws.services.ecs.model.NetworkMode;
import io.floci.aws.services.ecs.model.TaskDefinition;
import io.floci.aws.services.s3.S3Service;
import io.floci.aws.services.secretsmanager.SecretsManagerService;
import io.floci.aws.services.ssm.SsmService;
import io.floci.core.docker.ContainerDetector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EcsContainerManagerRestrictedPolicyTest {

    private static final String POLICY = " is refused under floci.docker.restricted-container-policy"
            + " (FLOCI_DOCKER_RESTRICTED_CONTAINER_POLICY).";

    private ContainerBuilder containerBuilder;
    private ContainerLifecycleManager lifecycleManager;
    private EcsContainerManager manager;

    @BeforeEach
    void setUp() {
        EmulatorConfig config = mock(EmulatorConfig.class, RETURNS_DEEP_STUBS);
        when(config.docker().restrictedContainerPolicy()).thenReturn(true);
        when(config.services().ecs().allowPrivilegedContainers()).thenReturn(true);
        containerBuilder = mock(ContainerBuilder.class);
        lifecycleManager = mock(ContainerLifecycleManager.class);
        manager = new EcsContainerManager(containerBuilder, lifecycleManager,
                mock(ContainerLogStreamer.class), mock(ContainerDetector.class), config,
                mock(RegionResolver.class), mock(LaunchedContainerAwsEnv.class),
                mock(SsmService.class), mock(SecretsManagerService.class), mock(S3Service.class),
                mock(EcrRegistryManager.class), new HostVolumePolicy(config));
    }

    @Test
    void aPrivilegedTaskIsRefusedAtLaunchEvenWhenTheOperatorAllowsPrivilege() {
        ContainerDefinition container = container("worker");
        container.setPrivileged(true);
        TaskDefinition definition = new TaskDefinition();
        definition.setContainerDefinitions(List.of(container));

        AwsException failure = assertThrows(AwsException.class,
                () -> manager.startTask(new EcsTask(), definition, List.of(), "us-east-1"));

        assertEquals("ClientException", failure.getErrorCode());
        assertEquals(400, failure.getHttpStatus());
        assertEquals("privileged on container worker" + POLICY, failure.getMessage());
        verifyNoInteractions(containerBuilder, lifecycleManager);
    }

    @Test
    void theHostNetworkIsRefused() {
        assertRefused(NetworkMode.host, null, null, container("app"), "networkMode host" + POLICY);
    }

    @Test
    void theHostPidNamespaceIsRefused() {
        assertRefused(NetworkMode.bridge, "host", null, container("app"), "pidMode host" + POLICY);
    }

    @Test
    void theHostIpcNamespaceIsRefused() {
        assertRefused(NetworkMode.bridge, null, "host", container("app"), "ipcMode host" + POLICY);
    }

    @Test
    void anyAddedCapabilityIsRefused() {
        ContainerDefinition container = container("app");
        container.setUnparsed(Map.of("linuxParameters",
                Map.of("capabilities", Map.of("add", List.of("SYS_PTRACE")))));

        assertRefused(NetworkMode.bridge, null, null, container,
                "Adding the Linux capabilities [SYS_PTRACE] to container app" + POLICY);
    }

    @Test
    void aDeviceIsRefused() {
        ContainerDefinition container = container("app");
        container.setUnparsed(Map.of("linuxParameters",
                Map.of("devices", List.of(Map.of("hostPath", "/dev/fuse")))));

        assertRefused(NetworkMode.bridge, null, null, container, "linuxParameters.devices on container app" + POLICY);
    }

    @Test
    void anOrdinaryTaskDefinitionPasses() {
        ContainerDefinition container = container("app");
        container.setUser("1000");
        container.setUnparsed(Map.of("linuxParameters",
                Map.of("capabilities", Map.of("drop", List.of("ALL")), "initProcessEnabled", true)));

        assertDoesNotThrow(() -> manager.refuseUnderRestrictedPolicy(NetworkMode.awsvpc, "task", null,
                List.of(container)));
    }

    private void assertRefused(NetworkMode networkMode, String pidMode, String ipcMode,
                               ContainerDefinition container, String message) {
        AwsException failure = assertThrows(AwsException.class,
                () -> manager.refuseUnderRestrictedPolicy(networkMode, pidMode, ipcMode, List.of(container)));

        assertEquals("ClientException", failure.getErrorCode());
        assertEquals(400, failure.getHttpStatus());
        assertEquals(message, failure.getMessage());
    }

    private static ContainerDefinition container(String name) {
        ContainerDefinition container = new ContainerDefinition();
        container.setName(name);
        container.setImage("busybox:stable");
        return container;
    }
}

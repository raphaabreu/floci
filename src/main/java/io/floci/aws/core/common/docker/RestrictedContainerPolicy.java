package io.floci.aws.core.common.docker;

import io.floci.aws.config.EmulatorConfig;

/**
 * The operator's {@code floci.docker.restricted-container-policy}. When it is on, an API request cannot
 * start a caller-defined container with host-level reach (privilege, host namespaces, added capabilities,
 * devices, or a host path outside the approved roots), whatever each service's own allow switch says.
 */
public final class RestrictedContainerPolicy {

    public static final String SWITCH = "floci.docker.restricted-container-policy"
            + " (FLOCI_DOCKER_RESTRICTED_CONTAINER_POLICY)";

    private RestrictedContainerPolicy() {
    }

    public static boolean enabled(EmulatorConfig config) {
        if (config == null) {
            return false;
        }
        EmulatorConfig.DockerConfig docker = config.docker();
        return docker != null && docker.restrictedContainerPolicy();
    }

    /** The message refusing {@code what}, a request the policy forbids. */
    public static String refusal(String what) {
        return what + " is refused under " + SWITCH + ".";
    }
}

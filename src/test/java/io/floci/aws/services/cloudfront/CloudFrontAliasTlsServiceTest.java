package io.floci.aws.services.cloudfront;

import io.floci.aws.config.EmulatorConfig;
import io.floci.aws.config.TlsCertificateManager;
import io.floci.aws.core.common.AwsException;
import io.floci.aws.core.common.RegionResolver;
import io.floci.aws.core.storage.AccountAwareStorageBackend;
import io.floci.aws.core.storage.StorageFactory;
import io.floci.aws.services.cloudfront.model.Distribution;
import io.floci.aws.services.cloudfront.model.DistributionConfig;
import io.floci.aws.services.cloudfront.model.DistributionTenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The contract between distributions and the TLS certificate manager: every alias a distribution or
 * tenant is given is handed over once, after the resource is stored and with no service lock held,
 * and never for a request AWS would reject.
 */
class CloudFrontAliasTlsServiceTest {

    private static final String REGION = "us-east-1";
    private static final String ACCOUNT = "000000000000";
    private static final AtomicInteger CALLER_REFERENCES = new AtomicInteger();

    private TlsCertificateManager certificateManager;
    private CloudFrontService service;

    @BeforeEach
    void setUp() {
        Map<String, AccountAwareStorageBackend<?>> stores = new HashMap<>();
        StorageFactory storageFactory = mock(StorageFactory.class);
        when(storageFactory.create(anyString(), anyString(), any())).thenAnswer(invocation ->
                stores.computeIfAbsent(invocation.getArgument(1, String.class),
                        ignored -> AccountAwareStorageBackend.inMemory(ACCOUNT)));
        EmulatorConfig config = mock(EmulatorConfig.class);
        EmulatorConfig.DnsConfig dnsConfig = mock(EmulatorConfig.DnsConfig.class);
        EmulatorConfig.ServicesConfig servicesConfig = mock(EmulatorConfig.ServicesConfig.class);
        EmulatorConfig.CloudFrontServiceConfig cloudFrontConfig = mock(EmulatorConfig.CloudFrontServiceConfig.class);
        when(config.defaultAccountId()).thenReturn(ACCOUNT);
        when(config.hostname()).thenReturn(Optional.empty());
        when(config.effectiveBaseUrl()).thenReturn("http://localhost:4566");
        when(config.dns()).thenReturn(dnsConfig);
        when(dnsConfig.extraSuffixes()).thenReturn(Optional.empty());
        when(config.services()).thenReturn(servicesConfig);
        when(servicesConfig.cloudfront()).thenReturn(cloudFrontConfig);
        when(cloudFrontConfig.domainSuffix()).thenReturn(Optional.empty());
        certificateManager = mock(TlsCertificateManager.class);
        service = new CloudFrontService(storageFactory, config, new RegionResolver(REGION, ACCOUNT),
                certificateManager);
    }

    private static Distribution distribution(String... aliases) {
        DistributionConfig config = new DistributionConfig();
        config.setCallerReference("alias-tls-" + CALLER_REFERENCES.incrementAndGet());
        config.setEnabled(true);
        if (aliases.length > 0) {
            config.setAliases(List.of(aliases));
        }
        Distribution distribution = new Distribution();
        distribution.setConfig(config);
        return distribution;
    }

    @Test
    void createDistributionHandsEveryAliasToTheCertificateManager() {
        String alias = "cdn.dev.localhost.floci.io";
        String wildcard = "*.dev.localhost.floci.io";

        service.createDistribution(distribution(alias, wildcard), Map.of());

        verify(certificateManager).ensureHost(alias);
        verify(certificateManager).ensureHost(wildcard);
        verifyNoMoreInteractions(certificateManager);
    }

    @Test
    void distributionIsStoredBeforeTheCertificateIsExtended() {
        String alias = "cdn.dev.localhost.floci.io";
        doAnswer(invocation -> {
            assertNotNull(service.findByHost(alias),
                    "the distribution must already be stored while the certificate reloads");
            return null;
        }).when(certificateManager).ensureHost(alias);

        Distribution created = service.createDistribution(distribution(alias), Map.of());

        assertNotNull(service.getDistribution(created.getId()));
        verify(certificateManager).ensureHost(alias);
    }

    @Test
    void rejectedCreateRegistersNothing() {
        String alias = "cdn.dev.localhost.floci.io";
        service.createDistribution(distribution(alias), Map.of());
        clearInvocations(certificateManager);

        AwsException failure = assertThrows(AwsException.class,
                () -> service.createDistribution(distribution(alias), Map.of()));

        assertEquals("CNAMEAlreadyExists", failure.getErrorCode());
        verifyNoInteractions(certificateManager);
    }

    @Test
    void updateDistributionHandsItsAliasesToTheCertificateManager() {
        Distribution created = service.createDistribution(distribution(), Map.of());
        clearInvocations(certificateManager);
        String first = "one.dev.localhost.floci.io";
        String second = "two.dev.localhost.floci.io";

        service.updateDistribution(created.getId(), created.getEtag(), distribution(first, second));

        verify(certificateManager).ensureHost(first);
        verify(certificateManager).ensureHost(second);
        verifyNoMoreInteractions(certificateManager);
    }

    @Test
    void associateAliasHandsTheAliasToTheCertificateManager() {
        Distribution created = service.createDistribution(distribution(), Map.of());
        clearInvocations(certificateManager);
        String alias = "cdn.dev.localhost.floci.io";

        service.associateAlias(created.getId(), alias);

        verify(certificateManager).ensureHost(alias);
        verifyNoMoreInteractions(certificateManager);
    }

    @Test
    void rejectedAssociateAliasRegistersNothing() {
        Distribution created = service.createDistribution(distribution(), Map.of());
        clearInvocations(certificateManager);

        AwsException failure = assertThrows(AwsException.class,
                () -> service.associateAlias(created.getId(), " "));

        assertEquals("InvalidArgument", failure.getErrorCode());
        verifyNoInteractions(certificateManager);
    }

    @Test
    void tenantCreateAndUpdateHandTheirDomainsToTheCertificateManager() {
        Distribution tenantOnly = distribution();
        tenantOnly.getConfig().setConnectionMode("tenant-only");
        String distributionId = service.createDistribution(tenantOnly, Map.of()).getId();
        clearInvocations(certificateManager);

        DistributionTenant tenant = service.createDistributionTenant(distributionId, "acme",
                List.of("acme.dev.localhost.floci.io", "*.dev.localhost.floci.io"), Map.of(), null, null, null,
                null);
        verify(certificateManager).ensureHost("acme.dev.localhost.floci.io");
        verify(certificateManager).ensureHost("*.dev.localhost.floci.io");
        verifyNoMoreInteractions(certificateManager);
        clearInvocations(certificateManager);

        DistributionTenant unchanged = service.updateDistributionTenant(tenant.getId(), tenant.getEtag(), null, null,
                null, null, null, false);
        verifyNoInteractions(certificateManager);

        service.updateDistributionTenant(unchanged.getId(), unchanged.getEtag(), null,
                List.of("beta.dev.localhost.floci.io"), null, null, null, null);
        verify(certificateManager).ensureHost("beta.dev.localhost.floci.io");
        verifyNoMoreInteractions(certificateManager);
    }

    /**
     * The reissue blocks until the HTTPS listener has switched certificates. A second create that
     * arrives meanwhile must not queue behind it, so the hook runs outside the service lock.
     */
    @Test
    void noServiceLockIsHeldWhileTheCertificateReloads() throws Exception {
        AtomicBoolean nested = new AtomicBoolean();
        Thread[] concurrent = new Thread[1];
        String firstAlias = "one.dev.localhost.floci.io";
        String secondAlias = "two.dev.localhost.floci.io";
        doAnswer(invocation -> {
            if (nested.compareAndSet(false, true)) {
                concurrent[0] = new Thread(() -> service.createDistribution(distribution(secondAlias), Map.of()));
                concurrent[0].start();
                concurrent[0].join(5000);
                assertFalse(concurrent[0].isAlive(), "a create must not wait for another create's TLS reload");
            }
            return null;
        }).when(certificateManager).ensureHost(anyString());

        service.createDistribution(distribution(firstAlias), Map.of());

        verify(certificateManager).ensureHost(firstAlias);
        verify(certificateManager).ensureHost(secondAlias);
        assertEquals(2, service.listDistributions(null, 100).size());
    }
}

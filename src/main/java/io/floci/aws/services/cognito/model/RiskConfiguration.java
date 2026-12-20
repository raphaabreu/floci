package io.floci.aws.services.cognito.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.quarkus.runtime.annotations.RegisterForReflection;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SetRiskConfiguration's stored threat-protection settings for one scope: the user pool, or one
 * of its app clients. Each configuration is kept as the request gave it, so DescribeRiskConfiguration
 * reports back the shape that was set, and is null while that part is unset.
 */
@RegisterForReflection
@JsonIgnoreProperties(ignoreUnknown = true)
public class RiskConfiguration {
    private Map<String, Object> compromisedCredentialsRiskConfiguration;
    private Map<String, Object> accountTakeoverRiskConfiguration;
    private Map<String, Object> riskExceptionConfiguration;
    private long lastModifiedDate;

    public Map<String, Object> getCompromisedCredentialsRiskConfiguration() {
        return compromisedCredentialsRiskConfiguration;
    }

    public void setCompromisedCredentialsRiskConfiguration(Map<String, Object> compromisedCredentialsRiskConfiguration) {
        this.compromisedCredentialsRiskConfiguration = copyOf(compromisedCredentialsRiskConfiguration);
    }

    public Map<String, Object> getAccountTakeoverRiskConfiguration() {
        return accountTakeoverRiskConfiguration;
    }

    public void setAccountTakeoverRiskConfiguration(Map<String, Object> accountTakeoverRiskConfiguration) {
        this.accountTakeoverRiskConfiguration = copyOf(accountTakeoverRiskConfiguration);
    }

    public Map<String, Object> getRiskExceptionConfiguration() {
        return riskExceptionConfiguration;
    }

    public void setRiskExceptionConfiguration(Map<String, Object> riskExceptionConfiguration) {
        this.riskExceptionConfiguration = copyOf(riskExceptionConfiguration);
    }

    public long getLastModifiedDate() { return lastModifiedDate; }
    public void setLastModifiedDate(long lastModifiedDate) { this.lastModifiedDate = lastModifiedDate; }

    private static Map<String, Object> copyOf(Map<String, Object> configuration) {
        return configuration == null ? null : new LinkedHashMap<>(configuration);
    }
}

package com.securepay.fraud;

import com.securepay.config.SecurePayProperties;
import com.securepay.fraud.RiskModels.MlPrediction;
import com.securepay.fraud.RiskModels.ModelReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Calls the Python ML service (ml-service/api). If it is disabled, slow or down, we return empty and the
 * risk engine carries on with rules and behavioural checks only, so the bank keeps working without ML.
 */
@Component
public class MlClient {

    private static final Logger log = LoggerFactory.getLogger(MlClient.class);

    private final boolean enabled;
    private final RestClient client;

    private final com.securepay.config.PaymentMetrics metrics;

    public MlClient(SecurePayProperties props, com.securepay.config.PaymentMetrics metrics) {
        this.metrics = metrics;
        this.enabled = props.ml().enabled();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.ml().timeoutMs());
        factory.setReadTimeout(props.ml().timeoutMs());
        this.client = RestClient.builder().baseUrl(props.ml().url()).requestFactory(factory).build();
    }

    /** JSON returned by POST /predict on the Python service. */
    public record PredictResponse(double fraud_probability, String model_version, Boolean flagged,
                                  List<ModelReason> reasons) {
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** "UP", "NO_MODEL", "DOWN" or "DISABLED". */
    public String health() {
        if (!enabled) return "DISABLED";
        try {
            Map<?, ?> body = client.get().uri("/health").retrieve().body(Map.class);
            return body != null && Boolean.TRUE.equals(body.get("model_loaded")) ? "UP" : "NO_MODEL";
        } catch (Exception e) {
            return "DOWN";
        }
    }

    /** Version and evaluation metrics of the loaded model, if the service is reachable. */
    public Optional<Map<String, Object>> modelInfo() {
        if (!enabled) return Optional.empty();
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = client.get().uri("/model").retrieve().body(Map.class);
            return Optional.ofNullable(body);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public Optional<MlPrediction> predict(Map<String, Object> features) {
        if (!enabled) return Optional.empty();
        long start = System.nanoTime();
        try {
            PredictResponse r = client.post().uri("/predict")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(features)
                    .retrieve()
                    .body(PredictResponse.class);
            metrics.recordMlCall("ok", System.nanoTime() - start);
            if (r == null || r.fraud_probability() < 0 || r.fraud_probability() > 1) return Optional.empty();
            return Optional.of(new MlPrediction(r.fraud_probability(), r.model_version(), Boolean.TRUE.equals(r.flagged()),
                    r.reasons() == null ? List.of() : List.copyOf(r.reasons())));
        } catch (Exception e) {
            metrics.recordMlCall("unavailable", System.nanoTime() - start);
            log.warn("ML service unavailable, using rules only: {}", e.getMessage());
            return Optional.empty();
        }
    }
}

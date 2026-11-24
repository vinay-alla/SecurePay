package com.securepay.fraud;

import com.securepay.config.SecurePayProperties;
import com.securepay.fraud.RiskModels.MlPrediction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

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

    public MlClient(SecurePayProperties props) {
        this.enabled = props.ml().enabled();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.ml().timeoutMs());
        factory.setReadTimeout(props.ml().timeoutMs());
        this.client = RestClient.builder().baseUrl(props.ml().url()).requestFactory(factory).build();
    }

    /** JSON returned by POST /predict on the Python service. */
    public record PredictResponse(double fraud_probability, String model_version) {
    }

    public Optional<MlPrediction> predict(Map<String, Object> features) {
        if (!enabled) return Optional.empty();
        try {
            PredictResponse r = client.post().uri("/predict")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(features)
                    .retrieve()
                    .body(PredictResponse.class);
            if (r == null || r.fraud_probability() < 0 || r.fraud_probability() > 1) return Optional.empty();
            return Optional.of(new MlPrediction(r.fraud_probability(), r.model_version()));
        } catch (Exception e) {
            log.warn("ML service unavailable, using rules only: {}", e.getMessage());
            return Optional.empty();
        }
    }
}

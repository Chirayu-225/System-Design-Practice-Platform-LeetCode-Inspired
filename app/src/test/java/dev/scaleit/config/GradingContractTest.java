package dev.scaleit.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GradingContractTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @Test
    void realContractLoadsAndIsVersion3() throws Exception {
        assertEquals(3, new GradingContract(OM).version());
    }

    @Test
    void startupFailsIfJavaAndContractDisagreeOnAScore() throws Exception {
        JsonNode bad = OM.readTree("""
                {"minWeight": 0, "maxWeight": 5, "vectors": [{"name": "deliberately wrong", "weights": null,
                 "scores": {"requirements": 5, "architecture": 5, "data_model": 5, "scalability": 5,
                            "tradeoffs": 5, "reliability_security": 5},
                 "overall": 9.9}]}""");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> GradingContract.checkWeighting(bad));
        assertTrue(e.getMessage().contains("deliberately wrong"));
    }

    @Test
    void startupFailsIfWeightRangeDrifts() throws Exception {
        JsonNode bad = OM.readTree("{\"minWeight\": 0, \"maxWeight\": 10, \"vectors\": []}");
        assertThrows(IllegalStateException.class, () -> GradingContract.checkWeighting(bad));
    }
}

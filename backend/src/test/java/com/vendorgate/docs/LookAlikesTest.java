package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LookAlikesTest {
    private static String fix(String field, String value, String country) {
        Map<String, String> f = new HashMap<>(Map.of(field, value, "country", country));
        LookAlikes.fix(f);
        return f.get(field);
    }

    @Test
    void onlyLettersThatLookAlikeAreCorrected() {
        assertThat(fix("gstin", "27ZZQCG201611ZF", "India")).isEqualTo("27ZZQCG2016I1ZF");
        assertThat(fix("pan", "ZZQCG20161", "India")).isEqualTo("ZZQCG2016I");
        assertThat(fix("ifsc", "ZNDBO000260", "India")).isEqualTo("ZNDB0000260");
        assertThat(fix("accountNumber", "DE69 O609 5371 2560 6811 69", "Germany")).isEqualTo("DE69060953712560681169");
        assertThat(fix("taxNumber", "91OOOOOOMA4821452W", "China")).isEqualTo("91000000MA4821452W");
    }

    @Test
    void aRealMistakeStaysAsItIsPrinted() {
        assertThat(fix("gstin", "27ZZQCG2116I1ZF", "India")).isEqualTo("27ZZQCG2116I1ZF");
        assertThat(fix("pan", "ZZQC12016I", "India")).isEqualTo("ZZQCI2016I"); // a 1 where only an I can be
        assertThat(fix("pan", "ZZQC72016I", "India")).isEqualTo("ZZQC72016I");
        assertThat(fix("accountNumber", "DE69 0609 5371 2560 6811 68", "Germany")).isEqualTo("DE69 0609 5371 2560 6811 68");
        assertThat(fix("taxNumber", "91000000MA4821453W", "China")).isEqualTo("91000000MA4821453W");
    }
}

package com.vendorgate.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReadingsTest {
    private static String other(String field, String first, String... second) {
        return Readings.other(field, first, List.of(second));
    }

    @Test
    void aDigitMoreLessOrDifferentIsAnotherNumber() {
        for (String s : List.of("990010507187", "990010570188", "99001057018", "9900105701877", "9900 1050 7187")) assertThat(other("accountNumber", "990010570187", s)).as(s).isEqualTo(s);
        assertThat(other("pan", "ZZUFV1072K", "ZZUFV0172K")).isEqualTo("ZZUFV0172K");
        assertThat(other("ifsc", "ZNDB0000303", "ZNDB0000308")).isEqualTo("ZNDB0000308");
        // Of several, the one that looks most like it.
        assertThat(other("accountNumber", "990010570187", "123456789012", "990010570178", "990010507178")).isEqualTo("990010570178");
    }

    @Test
    void theSameNumberInOtherWordsIsNot() {
        for (String s : List.of("990010570187", "9900 1057 0187", "9900-1057-0187", "A/c 990010570187", "No. 990010570187", "990010570187 / ZNDB0000303")) assertThat(other("accountNumber", "990010570187", s)).as(s).isNull();
        assertThat(other("pan", "ZZUFV1072K", "ZZUFV1O72K")).as("only a digit can stand there").isNull();
        assertThat(other("accountNumber", "990010570187", "990010507187", "990010570187")).as("it is there as well").isNull();
        assertThat(other("accountNumber", "990010570187", "123456789012")).as("another kind of number").isNull();
        assertThat(other("accountNumber", "990010570187")).isNull();
        assertThat(other("accountNumber", null, "990010570187")).isNull();
        assertThat(other("accountNumber", "990010570187", "", "-", "12")).isNull();
        // For words, a part of them is enough.
        assertThat(other("contactName", "Asha Testwala", "Asha Testwal")).isNull();
        assertThat(other("contactName", "Asha Testwala", "Asha Testvala")).isEqualTo("Asha Testvala");
    }
}

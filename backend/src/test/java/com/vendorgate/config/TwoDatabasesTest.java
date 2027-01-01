package com.vendorgate.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What the two databases do is in ReserveTest. */
class TwoDatabasesTest {

    /** Both are on the page of the same project, so somebody can take the second one for a reserve. */
    @Test
    void neonHasTwoAddressesForTheSameDatabase() {
        String usual = "jdbc:postgresql://ep-quiet-sun-a1b2c3.ap-southeast-1.aws.neon.tech/neondb?sslmode=require";
        assertThat(TwoDatabases.samePlace(usual, "jdbc:postgresql://ep-quiet-sun-a1b2c3-pooler.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&x=1")).isTrue();
        assertThat(TwoDatabases.samePlace(usual, "jdbc:postgresql://ep-loud-moon-d4e5f6.ap-southeast-2.aws.neon.tech/neondb?sslmode=require")).isFalse();
        assertThat(TwoDatabases.samePlace(usual, usual.replace("/neondb", "/other"))).isFalse();
    }
}

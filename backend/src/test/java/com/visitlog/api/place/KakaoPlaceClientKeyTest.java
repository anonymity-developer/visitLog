package com.visitlog.api.place;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KakaoPlaceClientKeyTest {

    private static final String BASE = "http://127.0.0.1:9";

    @Test
    void blankKeyDisablesSearch() {
        assertThat(new KakaoPlaceClient("  ", BASE).enabled()).isFalse();
    }

    @Test
    void keyWithStrayNonAsciiCharacterDisablesSearchInsteadOfFailingEachRequest() {
        assertThat(new KakaoPlaceClient("abc123ㅋ", BASE).enabled()).isFalse();
        assertThat(new KakaoPlaceClient("abc 123", BASE).enabled()).isFalse();
    }

    @Test
    void asciiKeyWithSurroundingWhitespaceIsUsed() {
        assertThat(new KakaoPlaceClient(" abc123 \n", BASE).enabled()).isTrue();
    }
}

package org.commonmark.internal.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EscapingTest {

    @Test
    void percentEncodeUrlPreservesEscapesBetweenUnicodeRuns() {
        assertThat(Escaping.percentEncodeUrl("東京%2f日本%a🌏"))
                .isEqualTo("%E6%9D%B1%E4%BA%AC%2f%E6%97%A5%E6%9C%AC%25a%F0%9F%8C%8F");
    }

    @Test
    void testEscapeHtml() {
        assertThat(Escaping.escapeHtml("nothing to escape")).isEqualTo("nothing to escape");
        assertThat(Escaping.escapeHtml("&")).isEqualTo("&amp;");
        assertThat(Escaping.escapeHtml("<")).isEqualTo("&lt;");
        assertThat(Escaping.escapeHtml(">")).isEqualTo("&gt;");
        assertThat(Escaping.escapeHtml("\"")).isEqualTo("&quot;");
        assertThat(Escaping.escapeHtml("< start")).isEqualTo("&lt; start");
        assertThat(Escaping.escapeHtml("end >")).isEqualTo("end &gt;");
        assertThat(Escaping.escapeHtml("< both >")).isEqualTo("&lt; both &gt;");
        assertThat(Escaping.escapeHtml("< middle & too >")).isEqualTo("&lt; middle &amp; too &gt;");
    }
}

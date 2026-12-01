package dev.scaleit.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownRendererTest {

    private final MarkdownRenderer md = new MarkdownRenderer();

    @Test
    void brInsideTableCellBecomesALineBreak() {
        String html = md.render("| Req | Detail |\n|---|---|\n| Books | one<br>two<br/>three<br /> four |\n");
        assertThat(html).contains("one<br>two<br>three<br> four");
        assertThat(html).doesNotContain("&lt;br");
    }

    @Test
    void brIsCaseInsensitive() {
        assertThat(md.render("a<BR>b")).contains("a<br>b");
    }

    @Test
    void otherHtmlStaysEscaped() {
        String html = md.render("x <script>alert(1)</script> <img src=x onerror=alert(1)> <b>bold</b> <br onclick=alert(1)>");
        assertThat(html).doesNotContain("<script").doesNotContain("<img").doesNotContain("<b>").doesNotContain("onclick=alert(1)>");
        assertThat(html).contains("&lt;script&gt;").contains("&lt;img").contains("&lt;b&gt;").contains("&lt;br onclick");
    }

    @Test
    void brInsideCodeStaysLiteralText() {
        assertThat(md.render("`a<br>b`")).contains("&lt;br&gt;").doesNotContain("<br>");
    }

    @Test
    void javascriptLinksStillSanitised() {
        assertThat(md.render("[x](javascript:alert(1))")).doesNotContain("javascript:");
    }
}

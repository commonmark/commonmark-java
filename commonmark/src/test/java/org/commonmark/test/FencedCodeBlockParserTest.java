package org.commonmark.test;

import static org.assertj.core.api.Assertions.assertThat;

import org.commonmark.node.FencedCodeBlock;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.testutil.RenderingTestCase;
import org.junit.jupiter.api.Test;

public class FencedCodeBlockParserTest extends RenderingTestCase {

    private static final Parser PARSER = Parser.builder().build();
    private static final HtmlRenderer RENDERER = HtmlRenderer.builder().build();

    @Test
    public void backtickInfo() {
        var s =
                """
                ```info ~ test
                code
                ```
                """;
        var document = PARSER.parse(s);
        FencedCodeBlock codeBlock = (FencedCodeBlock) document.getFirstChild();
        assertThat(codeBlock.getInfo()).isEqualTo("info ~ test");
        assertThat(codeBlock.getLiteral()).isEqualTo("code\n");
    }

    @Test
    public void backtickInfoCanStartWithTilde() {
        var s =
                """
                ```~/.bashrc
                code
                ```
                """;
        var document = PARSER.parse(s);
        FencedCodeBlock codeBlock = (FencedCodeBlock) document.getFirstChild();
        assertThat(codeBlock.getFenceCharacter()).isEqualTo("`");
        assertThat(codeBlock.getOpeningFenceLength()).isEqualTo(3);
        assertThat(codeBlock.getInfo()).isEqualTo("~/.bashrc");
        assertThat(codeBlock.getLiteral()).isEqualTo("code\n");
    }

    @Test
    public void tildeInfoCanStartWithBacktick() {
        assertRendering(
                """
                ~~~`info`
                code
                ~~~
                """,
                """
                <pre><code class="language-`info`">code
                </code></pre>
                """);
    }

    @Test
    public void backtickInfoDoesntAllowBacktick() {
        assertRendering(
                """
                ```info ` test
                code
                ```
                """,
                """
                <p>```info ` test
                code</p>
                <pre><code></code></pre>
                """);
    }

    @Test
    public void backtickAndTildeCantBeMixed() {
        assertRendering(
                """
                ``~`
                code
                ``~`
                """,
                """
                <p><code>~` code </code>~`</p>
                """);
    }

    @Test
    public void closingCanHaveSpacesAfter() {
        assertRendering(
                """
                ```
                code
                ```  \s
                """,
                """
                <pre><code>code
                </code></pre>
                """);
    }

    @Test
    public void closingCanNotHaveNonSpaces() {
        assertRendering(
                """
                ```
                code
                ``` a
                """,
                """
                <pre><code>code
                ``` a
                </code></pre>
                """);
    }

    @Test
    public void fenceIndentIsRemovedFromTabIndentedContent() {
        // The tab is 4 columns wide, the fence indent removes 2 of them
        assertRendering("  ```\n\tfoo\n  ```\n", "<pre><code>  foo\n</code></pre>\n");
    }

    @Test
    public void fenceIndentIsRemovedAfterPartiallyConsumedTabInBlockQuote() {
        assertRendering(
                ">  ```\n>\t\tfoo\n>  ```\n",
                "<blockquote>\n<pre><code> \tfoo\n</code></pre>\n</blockquote>\n");
    }

    @Test
    public void issue151() {
        assertRendering(
                """
                ```
                this code

                should not have BRs or paragraphs in it
                ok
                ```
                """,
                """
                <pre><code>this code

                should not have BRs or paragraphs in it
                ok
                </code></pre>
                """);
    }

    @Override
    protected String render(String source) {
        return RENDERER.render(PARSER.parse(source));
    }
}

package org.commonmark.test;

import org.junit.jupiter.api.Test;

public class ListTightLooseTest extends CoreRenderingTestCase {

    @Test
    public void tight() {
        assertRendering(
                """
                - foo
                - bar
                + baz
                """,
                """
                <ul>
                <li>foo</li>
                <li>bar</li>
                </ul>
                <ul>
                <li>baz</li>
                </ul>
                """);
    }

    @Test
    public void loose() {
        assertRendering(
                """
                - foo

                - bar


                - baz
                """,
                """
                <ul>
                <li>
                <p>foo</p>
                </li>
                <li>
                <p>bar</p>
                </li>
                <li>
                <p>baz</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseNested() {
        assertRendering(
                """
                - foo
                  - bar


                    baz
                """,
                """
                <ul>
                <li>foo
                <ul>
                <li>
                <p>bar</p>
                <p>baz</p>
                </li>
                </ul>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseNested2() {
        assertRendering(
                """
                - a
                  - b

                    c
                - d
                """,
                """
                <ul>
                <li>a
                <ul>
                <li>
                <p>b</p>
                <p>c</p>
                </li>
                </ul>
                </li>
                <li>d</li>
                </ul>
                """);
    }

    @Test
    public void looseOuter() {
        assertRendering(
                """
                - foo
                  - bar


                  baz
                """,
                """
                <ul>
                <li>
                <p>foo</p>
                <ul>
                <li>bar</li>
                </ul>
                <p>baz</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseListItem() {
        assertRendering(
                """
                - one

                  two
                """,
                """
                <ul>
                <li>
                <p>one</p>
                <p>two</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void tightWithBlankLineAfter() {
        assertRendering(
                """
                - foo
                - bar

                """,
                """
                <ul>
                <li>foo</li>
                <li>bar</li>
                </ul>
                """);
    }

    @Test
    public void tightListWithCodeBlock() {
        assertRendering(
                """
                - a
                - ```
                  b


                  ```
                - c
                """,
                """
                <ul>
                <li>a</li>
                <li>
                <pre><code>b


                </code></pre>
                </li>
                <li>c</li>
                </ul>
                """);
    }

    @Test
    public void tightListWithCodeBlock2() {
        assertRendering(
                """
                * foo
                  ```
                  bar

                  ```
                  baz
                """,
                """
                <ul>
                <li>foo
                <pre><code>bar

                </code></pre>
                baz</li>
                </ul>
                """);
    }

    @Test
    public void looseEmptyListItem() {
        assertRendering(
                """
                * a
                *

                * c
                """,
                """
                <ul>
                <li>
                <p>a</p>
                </li>
                <li></li>
                <li>
                <p>c</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseBlankLineAfterCodeBlock() {
        assertRendering(
                """
                1. ```
                   foo
                   ```

                   bar
                """,
                """
                <ol>
                <li>
                <pre><code>foo
                </code></pre>
                <p>bar</p>
                </li>
                </ol>
                """);
    }

    @Test
    public void looseBlankLineAfterHtmlBlock() {
        assertRendering(
                """
                - <!-- comment -->

                  bar
                """,
                """
                <ul>
                <li>
                <!-- comment -->
                <p>bar</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseBlankLineAfterIndentedCodeBlock() {
        assertRendering(
                """
                -     foo

                  bar
                """,
                """
                <ul>
                <li>
                <pre><code>foo
                </code></pre>
                <p>bar</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void looseBlankLineAfterSetextHeading() {
        assertRendering(
                """
                - foo
                  -

                  bar
                """,
                """
                <ul>
                <li>
                <h2>foo</h2>
                <p>bar</p>
                </li>
                </ul>
                """);
    }

    @Test
    public void tightListWithIndentedCodeBlock() {
        assertRendering(
                """
                -     foo

                      bar
                  baz
                """,
                """
                <ul>
                <li>
                <pre><code>foo

                bar
                </code></pre>
                baz</li>
                </ul>
                """);
    }

    @Test
    public void tightOuterWithLooseNested() {
        // The blank line is between two blocks of the nested item, not between two blocks of the
        // outer item.
        assertRendering(
                """
                - a
                  - b

                    c
                  # d
                """,
                """
                <ul>
                <li>a
                <ul>
                <li>
                <p>b</p>
                <p>c</p>
                </li>
                </ul>
                <h1>d</h1>
                </li>
                </ul>
                """);
    }

    @Test
    public void tightListWithBlankLineInUnclosedFencedCodeBlock() {
        // The blank line is part of the fenced code block, so it doesn't separate the items
        assertRendering(
                """
                - a
                - ```

                - b
                """,
                """
                <ul>
                <li>a</li>
                <li>
                <pre><code>
                </code></pre>
                </li>
                <li>b</li>
                </ul>
                """);
    }

    @Test
    public void tightOuterWithBlankLineInNestedFencedCodeBlock() {
        assertRendering(
                """
                - - ```

                  b
                """,
                """
                <ul>
                <li>
                <ul>
                <li>
                <pre><code>
                </code></pre>
                </li>
                </ul>
                b</li>
                </ul>
                """);
    }

    @Test
    public void looseBlankLineAfterFencedCodeBlockInBlockQuote() {
        // The blank line ends the block quote, so it isn't part of the fenced code block
        assertRendering(
                """
                - > ```

                - b
                """,
                """
                <ul>
                <li>
                <blockquote>
                <pre><code></code></pre>
                </blockquote>
                </li>
                <li>
                <p>b</p>
                </li>
                </ul>
                """);
    }
}

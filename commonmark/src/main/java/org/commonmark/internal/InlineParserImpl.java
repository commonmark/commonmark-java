package org.commonmark.internal;

import java.util.*;
import org.commonmark.internal.inline.*;
import org.commonmark.internal.util.Escaping;
import org.commonmark.internal.util.LinkScanner;
import org.commonmark.node.*;
import org.commonmark.parser.InlineParser;
import org.commonmark.parser.InlineParserContext;
import org.commonmark.parser.SourceLines;
import org.commonmark.parser.beta.*;
import org.commonmark.parser.beta.Scanner;
import org.commonmark.parser.delimiter.DelimiterProcessor;
import org.commonmark.text.Characters;

public class InlineParserImpl implements InlineParser, InlineParserState {

    private final InlineParserContext context;
    private final List<InlineContentParserFactory> inlineContentParserFactories;
    private final Map<Character, DelimiterProcessor> delimiterProcessors;
    private final List<LinkProcessor> linkProcessors;
    private final BitSet specialCharacters;
    private final BitSet linkMarkers;
    private final int maxInlineNesting;

    /** Whether {@link #maxInlineNesting} is in effect, i.e. whether nesting depth is tracked. */
    private final boolean limitInlineNesting;

    // How deeply nested each inline node we created is, keyed by node identity. A node's depth is
    // one more than the deepest recorded depth among the nodes it wraps, so it accounts for its
    // whole subtree without having to walk it. Both emphasis-like delimiters and links/images
    // record here and read from here, so neither can be used to hide depth from the other.
    // Only maintained when limitInlineNesting is set.
    private final Map<Node, Integer> nestingDepths = new IdentityHashMap<>();

    private Map<Character, List<InlineContentParser>> inlineParsers;
    private Scanner scanner;
    private boolean includeSourceSpans;
    private int trailingSpaces;

    /**
     * Top delimiter (emphasis, strong emphasis or custom emphasis). (Brackets are on a separate
     * stack, different from the algorithm described in the spec.)
     */
    private Delimiter lastDelimiter;

    /** Top opening bracket (<code>[</code> or <code>![)</code>). */
    private Bracket lastBracket;

    public InlineParserImpl(InlineParserContext context) {
        this.context = context;
        this.inlineContentParserFactories =
                calculateInlineContentParserFactories(
                        context.getCustomInlineContentParserFactories());
        this.delimiterProcessors =
                calculateDelimiterProcessors(context.getCustomDelimiterProcessors());
        this.linkProcessors = calculateLinkProcessors(context.getCustomLinkProcessors());
        this.linkMarkers = calculateLinkMarkers(context.getCustomLinkMarkers());
        this.maxInlineNesting = context.getMaxInlineNesting();
        this.limitInlineNesting = maxInlineNesting != Integer.MAX_VALUE;
        this.specialCharacters =
                calculateSpecialCharacters(
                        linkMarkers,
                        this.delimiterProcessors.keySet(),
                        this.inlineContentParserFactories);
    }

    private List<InlineContentParserFactory> calculateInlineContentParserFactories(
            List<InlineContentParserFactory> customFactories) {
        // Custom parsers can override built-in parsers if they want, so make sure they are tried
        // first
        var list = new ArrayList<>(customFactories);
        list.add(new BackslashInlineParser.Factory());
        list.add(new BackticksInlineParser.Factory());
        list.add(new EntityInlineParser.Factory());
        list.add(new AutolinkInlineParser.Factory());
        list.add(new HtmlInlineParser.Factory());
        return list;
    }

    private List<LinkProcessor> calculateLinkProcessors(List<LinkProcessor> linkProcessors) {
        // Custom link processors can override the built-in behavior, so make sure they are tried
        // first
        var list = new ArrayList<>(linkProcessors);
        list.add(new CoreLinkProcessor());
        return list;
    }

    private static Map<Character, DelimiterProcessor> calculateDelimiterProcessors(
            List<DelimiterProcessor> delimiterProcessors) {
        var map = new HashMap<Character, DelimiterProcessor>();
        addDelimiterProcessors(
                Collections.unmodifiableList(
                        Arrays.asList(
                                new AsteriskDelimiterProcessor(),
                                new UnderscoreDelimiterProcessor())),
                map);
        addDelimiterProcessors(delimiterProcessors, map);
        return map;
    }

    private static void addDelimiterProcessors(
            Iterable<DelimiterProcessor> delimiterProcessors,
            Map<Character, DelimiterProcessor> map) {
        for (DelimiterProcessor delimiterProcessor : delimiterProcessors) {
            char opening = delimiterProcessor.getOpeningCharacter();
            char closing = delimiterProcessor.getClosingCharacter();
            if (opening == closing) {
                DelimiterProcessor old = map.get(opening);
                if (old != null && old.getOpeningCharacter() == old.getClosingCharacter()) {
                    StaggeredDelimiterProcessor s;
                    if (old instanceof StaggeredDelimiterProcessor) {
                        s = (StaggeredDelimiterProcessor) old;
                    } else {
                        s = new StaggeredDelimiterProcessor(opening);
                        s.add(old);
                    }
                    s.add(delimiterProcessor);
                    map.put(opening, s);
                } else {
                    addDelimiterProcessorForChar(opening, delimiterProcessor, map);
                }
            } else {
                addDelimiterProcessorForChar(opening, delimiterProcessor, map);
                addDelimiterProcessorForChar(closing, delimiterProcessor, map);
            }
        }
    }

    private static void addDelimiterProcessorForChar(
            char delimiterChar,
            DelimiterProcessor toAdd,
            Map<Character, DelimiterProcessor> delimiterProcessors) {
        DelimiterProcessor existing = delimiterProcessors.put(delimiterChar, toAdd);
        if (existing != null) {
            throw new IllegalArgumentException(
                    "Delimiter processor conflict with delimiter char '" + delimiterChar + "'");
        }
    }

    private static BitSet calculateLinkMarkers(Set<Character> linkMarkers) {
        var bitSet = new BitSet();
        for (var c : linkMarkers) {
            bitSet.set(c);
        }
        bitSet.set('!');
        return bitSet;
    }

    private static BitSet calculateSpecialCharacters(
            BitSet linkMarkers,
            Set<Character> delimiterCharacters,
            List<InlineContentParserFactory> inlineContentParserFactories) {
        BitSet bitSet = (BitSet) linkMarkers.clone();
        for (Character c : delimiterCharacters) {
            bitSet.set(c);
        }
        for (var factory : inlineContentParserFactories) {
            for (var c : factory.getTriggerCharacters()) {
                bitSet.set(c);
            }
        }
        bitSet.set('[');
        bitSet.set(']');
        bitSet.set('!');
        bitSet.set('\n');
        return bitSet;
    }

    private Map<Character, List<InlineContentParser>> createInlineContentParsers() {
        var map = new HashMap<Character, List<InlineContentParser>>();
        for (var factory : inlineContentParserFactories) {
            var parser = factory.create();
            for (var c : factory.getTriggerCharacters()) {
                map.computeIfAbsent(c, k -> new ArrayList<>()).add(parser);
            }
        }
        return map;
    }

    @Override
    public Scanner scanner() {
        return scanner;
    }

    /** Parse content in block into inline children, appending them to the block node. */
    @Override
    public void parse(SourceLines lines, Node block) {
        reset(lines);

        while (true) {
            var nodes = parseInline();
            if (nodes == null) {
                break;
            }
            for (Node node : nodes) {
                block.appendChild(node);
            }
        }

        processDelimiters(null);
        mergeChildTextNodes(block);
    }

    void reset(SourceLines lines) {
        this.scanner = Scanner.of(lines);
        this.includeSourceSpans = !lines.getSourceSpans().isEmpty();
        this.trailingSpaces = 0;
        this.lastDelimiter = null;
        this.lastBracket = null;
        this.nestingDepths.clear();
        this.inlineParsers = createInlineContentParsers();
    }

    private Text text(SourceLines sourceLines) {
        Text text = new Text(sourceLines.getContent());
        text.setSourceSpans(sourceLines.getSourceSpans());
        return text;
    }

    /**
     * Parse the next inline element in subject, advancing our position. On success, return the new
     * inline node. On failure, return null.
     */
    private List<? extends Node> parseInline() {
        char c = scanner.peek();

        switch (c) {
            case '[':
                return Collections.singletonList(parseOpenBracket());
            case ']':
                return Collections.singletonList(parseCloseBracket());
            case '\n':
                return Collections.singletonList(parseLineBreak());
            case Scanner.END:
                return null;
        }

        if (linkMarkers.get(c)) {
            var markerPosition = scanner.position();
            var nodes = parseLinkMarker();
            if (nodes != null) {
                return nodes;
            }
            // Reset and try other things (e.g. inline parsers below)
            scanner.setPosition(markerPosition);
        }

        // No inline parser, delimiter or other special handling.
        if (!specialCharacters.get(c)) {
            return Collections.singletonList(parseText());
        }

        List<InlineContentParser> inlineParsers = this.inlineParsers.get(c);
        if (inlineParsers != null) {
            Position position = scanner.position();
            for (InlineContentParser inlineParser : inlineParsers) {
                ParsedInline parsedInline = inlineParser.tryParse(this);
                if (parsedInline instanceof ParsedInlineImpl) {
                    ParsedInlineImpl parsedInlineImpl = (ParsedInlineImpl) parsedInline;
                    Node node = parsedInlineImpl.getNode();
                    scanner.setPosition(parsedInlineImpl.getPosition());
                    if (includeSourceSpans && node.getSourceSpans().isEmpty()) {
                        node.setSourceSpans(
                                scanner.getSource(position, scanner.position()).getSourceSpans());
                    }
                    return Collections.singletonList(node);
                } else {
                    // Reset position
                    scanner.setPosition(position);
                }
            }
        }

        DelimiterProcessor delimiterProcessor = delimiterProcessors.get(c);
        if (delimiterProcessor != null) {
            List<? extends Node> nodes = parseDelimiters(delimiterProcessor, c);
            if (nodes != null) {
                return nodes;
            }
        }

        // If we get here, even for a special/delimiter character, we will just treat it as text.
        return Collections.singletonList(parseText());
    }

    /** Attempt to parse delimiters like emphasis, strong emphasis or custom delimiters. */
    private List<? extends Node> parseDelimiters(
            DelimiterProcessor delimiterProcessor, char delimiterChar) {
        DelimiterData res = scanDelimiters(delimiterProcessor, delimiterChar);
        if (res == null) {
            return null;
        }

        List<Text> characters = res.characters;

        // Add entry to stack for this opener
        lastDelimiter =
                new Delimiter(characters, delimiterChar, res.canOpen, res.canClose, lastDelimiter);
        if (lastDelimiter.previous != null) {
            lastDelimiter.previous.next = lastDelimiter;
        }

        return characters;
    }

    /** Add open bracket to delimiter stack and add a text node to block's children. */
    private Node parseOpenBracket() {
        Position start = scanner.position();
        scanner.next();
        Position contentPosition = scanner.position();

        Text node = text(scanner.getSource(start, contentPosition));

        // Add entry to stack for this opener
        addBracket(Bracket.link(node, start, contentPosition, lastBracket, lastDelimiter));

        return node;
    }

    /** If next character is {@code [}, add a bracket to the stack. Otherwise, return null. */
    private List<? extends Node> parseLinkMarker() {
        var markerPosition = scanner.position();
        scanner.next();
        var bracketPosition = scanner.position();
        if (scanner.next('[')) {
            var contentPosition = scanner.position();
            var bangNode = text(scanner.getSource(markerPosition, bracketPosition));
            var bracketNode = text(scanner.getSource(bracketPosition, contentPosition));

            // Add entry to stack for this opener
            addBracket(
                    Bracket.withMarker(
                            bangNode,
                            markerPosition,
                            bracketNode,
                            bracketPosition,
                            contentPosition,
                            lastBracket,
                            lastDelimiter));
            return Collections.unmodifiableList(Arrays.asList(bangNode, bracketNode));
        } else {
            return null;
        }
    }

    /**
     * Try to match close bracket against an opening in the delimiter stack. Return either a link or
     * image, or a plain [ character. If there is a matching delimiter, remove it from the delimiter
     * stack.
     */
    private Node parseCloseBracket() {
        Position beforeClose = scanner.position();
        scanner.next();
        Position afterClose = scanner.position();

        // Get previous `[` or `![`
        Bracket opener = lastBracket;
        if (opener == null) {
            // No matching opener, just return a literal.
            return text(scanner.getSource(beforeClose, afterClose));
        }

        if (!opener.allowed) {
            // Matching opener, but it's not allowed, just return a literal.
            removeLastBracket();
            return text(scanner.getSource(beforeClose, afterClose));
        }

        var linkOrImage = parseLinkOrImage(opener, beforeClose);
        if (linkOrImage != null) {
            return linkOrImage;
        }
        scanner.setPosition(afterClose);

        // Nothing parsed, just parse the bracket as text and continue
        removeLastBracket();
        return text(scanner.getSource(beforeClose, afterClose));
    }

    private Node parseLinkOrImage(Bracket opener, Position beforeClose) {
        var linkInfo = parseLinkInfo(opener, beforeClose);
        if (linkInfo == null) {
            return null;
        }
        var processorStartPosition = scanner.position();

        for (var linkProcessor : linkProcessors) {
            var linkResult = linkProcessor.process(linkInfo, scanner, context);
            if (!(linkResult instanceof LinkResultImpl)) {
                // Reset position in case the processor used the scanner, and it didn't work out.
                scanner.setPosition(processorStartPosition);
                continue;
            }

            var result = (LinkResultImpl) linkResult;
            var node = result.getNode();
            var position = result.getPosition();
            var includeMarker = result.isIncludeMarker();

            switch (result.getType()) {
                case WRAP:
                    scanner.setPosition(position);
                    return wrapBracket(opener, node, includeMarker);
                case REPLACE:
                    scanner.setPosition(position);
                    return replaceBracket(opener, node, includeMarker);
            }
        }

        return null;
    }

    private LinkInfo parseLinkInfo(Bracket opener, Position beforeClose) {
        // Check to see if we have a link (or image, with a ! in front). The different types:
        // - Inline:       `[foo](/uri)` or with optional title `[foo](/uri "title")`
        // - Reference links
        //   - Full:      `[foo][bar]` (foo is the text and bar is the label that needs to match a
        // reference)
        //   - Collapsed: `[foo][]`    (foo is both the text and label)
        //   - Shortcut:  `[foo]`      (foo is both the text and label)

        // Starting position is after the closing `]`
        var afterClose = scanner.position();

        // Maybe an inline link/image
        var destinationTitle = parseInlineDestinationTitle(scanner);
        if (destinationTitle != null) {
            return new LinkInfoImpl(
                    opener.markerNode,
                    opener.bracketNode,
                    opener.contentPosition,
                    beforeClose,
                    null,
                    destinationTitle.destination,
                    destinationTitle.title,
                    afterClose);
        }
        // Not an inline link/image, rewind back to after `]`.
        scanner.setPosition(afterClose);

        // Maybe a reference link/image like `[foo][bar]`, `[foo][]` or `[foo]`.
        // Note that even `[foo](` could be a valid link if foo is a reference, which is why we try
        // this even if the `(` failed to be parsed as an inline link/image before.

        // See if there's a link label like `[bar]` or `[]`
        var label = parseLinkLabel(scanner);
        if (label == null) {
            // No label, rewind back
            scanner.setPosition(afterClose);
        }
        var textIsReference = label == null || label.isEmpty();
        if (opener.bracketAfter && textIsReference && opener.markerNode == null) {
            // In case of shortcut or collapsed links, the text is used as the reference. But the
            // reference is not allowed to contain an unescaped bracket, so if that's the case we
            // don't need to continue. This is an optimization.
            return null;
        }

        return new LinkInfoImpl(
                opener.markerNode,
                opener.bracketNode,
                opener.contentPosition,
                beforeClose,
                label,
                null,
                null,
                afterClose);
    }

    private Node wrapBracket(Bracket opener, Node wrapperNode, boolean includeMarker) {
        // Wrapping this content would nest it one level deeper. Images can contain images, so
        // without a limit input like "![".repeat(n) + "x" + "](u)".repeat(n) nests arbitrarily
        // deep, same as for delimiters. Bail out before changing anything; the caller then treats
        // the brackets as plain text.
        //
        // Note that this can under-count by whatever nesting the processDelimiters call below adds
        // to the content afterwards (e.g. "[*a*](u)" with a limit of 1 still wraps, resulting in
        // depth 2). That's bounded: the depth recorded at the end of this method is exact by then,
        // so anything wrapping the result sees the true depth, and the tree can exceed the limit by
        // at most one level.
        if (limitInlineNesting && opener.contentNestingDepth >= maxInlineNesting) {
            return null;
        }

        // Add all nodes between the opening bracket and now (closing bracket) as child nodes of the
        // link
        Node n = opener.bracketNode.getNext();
        while (n != null) {
            Node next = n.getNext();
            wrapperNode.appendChild(n);
            n = next;
        }

        if (includeSourceSpans) {
            var startPosition =
                    includeMarker && opener.markerPosition != null
                            ? opener.markerPosition
                            : opener.bracketPosition;
            wrapperNode.setSourceSpans(
                    scanner.getSource(startPosition, scanner.position()).getSourceSpans());
        }

        // Process delimiters such as emphasis inside link/image
        processDelimiters(opener.previousDelimiter);
        mergeChildTextNodes(wrapperNode);
        // We don't need the corresponding text node anymore, we turned it into a link/image node
        if (includeMarker && opener.markerNode != null) {
            opener.markerNode.unlink();
        }
        opener.bracketNode.unlink();
        removeLastBracket();

        // Record the depth after removing the bracket, so that it counts towards the content of the
        // enclosing bracket (if any) instead of this one. Note that processDelimiters above may
        // have nested the content further, which contentNestingDepth includes by now.
        recordNestingDepth(wrapperNode, opener.contentNestingDepth + 1);

        // Links within links are not allowed. We found this link, so there can be no other links
        // around it.
        if (opener.markerNode == null) {
            disallowPreviousLinks();
        }

        return wrapperNode;
    }

    private Node replaceBracket(Bracket opener, Node node, boolean includeMarker) {
        // Remove delimiters (but keep text nodes)
        while (lastDelimiter != null && lastDelimiter != opener.previousDelimiter) {
            removeDelimiterKeepNode(lastDelimiter);
        }

        if (includeSourceSpans) {
            var startPosition =
                    includeMarker && opener.markerPosition != null
                            ? opener.markerPosition
                            : opener.bracketPosition;
            node.setSourceSpans(
                    scanner.getSource(startPosition, scanner.position()).getSourceSpans());
        }

        removeLastBracket();

        // Remove nodes that we added since the opener, because we're replacing them
        Node n =
                includeMarker && opener.markerNode != null ? opener.markerNode : opener.bracketNode;
        while (n != null) {
            var next = n.getNext();
            n.unlink();
            n = next;
        }

        // Record the depth after removing the bracket, so that it counts towards the content of the
        // enclosing bracket (if any) instead of this one. The replacement node typically has no
        // children (e.g. a footnote reference), but a LinkProcessor is free to attach some, so
        // measure them.
        recordNestingDepth(node, nestingDepthOfSiblings(node.getFirstChild(), null) + 1);

        // Links within links are not allowed. We found this link, so there can be no other links
        // around it. Note that this makes any syntax like `[foo]` behave the same as built-in
        // links, which is probably a good default (it works for footnotes). It might be useful for
        // a `LinkProcessor` to be able to specify the behavior; something we could add to
        // `LinkResult` in the future if requested.
        if (opener.markerNode == null || !includeMarker) {
            disallowPreviousLinks();
        }

        return node;
    }

    private void addBracket(Bracket bracket) {
        if (lastBracket != null) {
            lastBracket.bracketAfter = true;
        }
        lastBracket = bracket;
    }

    private void removeLastBracket() {
        var bracket = lastBracket;
        lastBracket = bracket.previous;
        // Whatever was nested inside this bracket is now content of the enclosing bracket, either
        // as the child nodes of the link/image this bracket formed, or (if it didn't form one) as
        // the nodes that were between the brackets.
        if (lastBracket != null && bracket.contentNestingDepth > lastBracket.contentNestingDepth) {
            lastBracket.contentNestingDepth = bracket.contentNestingDepth;
        }
    }

    private void disallowPreviousLinks() {
        Bracket bracket = lastBracket;
        while (bracket != null) {
            if (bracket.markerNode == null) {
                // Disallow link opener. It will still get matched, but will not result in a link.
                bracket.allowed = false;
            }
            bracket = bracket.previous;
        }
    }

    /** Try to parse the destination and an optional title for an inline link/image. */
    private static DestinationTitle parseInlineDestinationTitle(Scanner scanner) {
        if (!scanner.next('(')) {
            return null;
        }

        scanner.whitespace();
        String dest = parseLinkDestination(scanner);
        if (dest == null) {
            return null;
        }

        String title = null;
        int whitespace = scanner.whitespace();
        // title needs a whitespace before
        if (whitespace >= 1) {
            title = parseLinkTitle(scanner);
            scanner.whitespace();
        }
        if (!scanner.next(')')) {
            // Don't have a closing `)`, so it's not a destination and title.
            // Note that something like `[foo](` could still be valid later, `(` will just be text.
            return null;
        }
        return new DestinationTitle(dest, title);
    }

    /** Attempt to parse link destination, returning the string or null if no match. */
    private static String parseLinkDestination(Scanner scanner) {
        char delimiter = scanner.peek();
        Position start = scanner.position();
        if (!LinkScanner.scanLinkDestination(scanner)) {
            return null;
        }

        String dest;
        if (delimiter == '<') {
            // chop off surrounding <..>:
            String rawDestination = scanner.getSource(start, scanner.position()).getContent();
            dest = rawDestination.substring(1, rawDestination.length() - 1);
        } else {
            dest = scanner.getSource(start, scanner.position()).getContent();
        }

        return Escaping.unescapeString(dest);
    }

    /** Attempt to parse link title (sans quotes), returning the string or null if no match. */
    private static String parseLinkTitle(Scanner scanner) {
        Position start = scanner.position();
        if (!LinkScanner.scanLinkTitle(scanner)) {
            return null;
        }

        // chop off ', " or parens
        String rawTitle = scanner.getSource(start, scanner.position()).getContent();
        String title = rawTitle.substring(1, rawTitle.length() - 1);
        return Escaping.unescapeString(title);
    }

    /** Attempt to parse a link label, returning the label between the brackets or null. */
    static String parseLinkLabel(Scanner scanner) {
        if (!scanner.next('[')) {
            return null;
        }

        Position start = scanner.position();
        if (!LinkScanner.scanLinkLabelContent(scanner)) {
            return null;
        }
        Position end = scanner.position();

        if (!scanner.next(']')) {
            return null;
        }

        String content = scanner.getSource(start, end).getContent();
        // spec: A link label can have at most 999 characters inside the square brackets.
        if (content.length() > 999) {
            return null;
        }

        return content;
    }

    private Node parseLineBreak() {
        scanner.next();

        var hard = trailingSpaces >= 2;
        trailingSpaces = 0;
        if (hard) {
            return new HardLineBreak();
        } else {
            return new SoftLineBreak();
        }
    }

    /**
     * Parse the next character as plain text, and possibly more if the following characters are
     * non-special.
     */
    private Node parseText() {
        Position start = scanner.position();
        scanner.next();
        char c;
        while (true) {
            c = scanner.peek();
            if (c == Scanner.END || specialCharacters.get(c)) {
                break;
            }
            scanner.next();
        }

        SourceLines source = scanner.getSource(start, scanner.position());
        String content = source.getContent();

        if (c == '\n') {
            // We parsed until the end of the line. Trim any trailing spaces and remember them (for
            // hard line breaks).
            int end = Characters.skipBackwards(' ', content, content.length() - 1, 0) + 1;
            trailingSpaces = content.length() - end;
            content = content.substring(0, end);
        } else if (c == Scanner.END) {
            // For the last line, both tabs and spaces are trimmed for some reason (checked with
            // commonmark.js).
            int end = Characters.skipSpaceTabBackwards(content, content.length() - 1, 0) + 1;
            content = content.substring(0, end);
        }

        Text text = new Text(content);
        text.setSourceSpans(source.getSourceSpans());
        return text;
    }

    /**
     * Scan a sequence of characters with code delimiterChar, and return information about the
     * number of delimiters and whether they are positioned such that they can open and/or close
     * emphasis or strong emphasis.
     *
     * @return information about delimiter run, or {@code null}
     */
    private DelimiterData scanDelimiters(
            DelimiterProcessor delimiterProcessor, char delimiterChar) {
        int before = scanner.peekPreviousCodePoint();
        Position start = scanner.position();

        // Quick check to see if we have enough delimiters.
        int delimiterCount = scanner.matchMultiple(delimiterChar);
        if (delimiterCount < delimiterProcessor.getMinLength()) {
            scanner.setPosition(start);
            return null;
        }

        // We do have enough, extract a text node for each delimiter character.
        List<Text> delimiters = new ArrayList<>();
        scanner.setPosition(start);
        Position positionBefore = start;
        BitSet unescaped = new BitSet();
        unescaped.set(0);
        while (scanner.next(delimiterChar)) {
            Text delimiter = text(scanner.getSource(positionBefore, scanner.position()));
            // Remember that the character was not escaped, so that it can be rendered the same way
            // if it doesn't end up being used for emphasis (see Text#getUnescapedDelimiters).
            delimiter.setUnescapedDelimiters(unescaped);
            delimiters.add(delimiter);
            positionBefore = scanner.position();
        }

        int after = scanner.peekCodePoint();

        // We could be more lazy here, in most cases we don't need to do every match case.
        boolean beforeIsPunctuation =
                before == Scanner.END || Characters.isPunctuationCodePoint(before);
        boolean beforeIsWhitespace =
                before == Scanner.END || Characters.isWhitespaceCodePoint(before);
        boolean afterIsPunctuation =
                after == Scanner.END || Characters.isPunctuationCodePoint(after);
        boolean afterIsWhitespace = after == Scanner.END || Characters.isWhitespaceCodePoint(after);

        boolean leftFlanking =
                !afterIsWhitespace
                        && (!afterIsPunctuation || beforeIsWhitespace || beforeIsPunctuation);
        boolean rightFlanking =
                !beforeIsWhitespace
                        && (!beforeIsPunctuation || afterIsWhitespace || afterIsPunctuation);
        boolean canOpen;
        boolean canClose;
        if (delimiterChar == '_') {
            canOpen = leftFlanking && (!rightFlanking || beforeIsPunctuation);
            canClose = rightFlanking && (!leftFlanking || afterIsPunctuation);
        } else {
            canOpen = leftFlanking && delimiterChar == delimiterProcessor.getOpeningCharacter();
            canClose = rightFlanking && delimiterChar == delimiterProcessor.getClosingCharacter();
        }

        return new DelimiterData(delimiters, canOpen, canClose);
    }

    private void processDelimiters(Delimiter stackBottom) {
        // Keep track of the bottom of each kind of opener to have a lower bound on search
        var openerBottoms = new HashMap<DelimiterSearchKey, Delimiter>();

        // Some delimiter processors only consume part of a run per call (e.g. 2 characters for
        // StrongEmphasis), so a run can be matched over and over, each time nesting the node just
        // created one level deeper inside a new one. Input like "*".repeat(n) + "x" + "*".repeat(n)
        // therefore nests as deep as the input is long, which would overflow the stack of any
        // recursive consumer of the tree (e.g. a renderer).
        //
        // To limit that, a match is only allowed if the node it creates would be nested at most
        // maxInlineNesting levels deep, which is one more than the deepest of the nodes it wraps
        // (see nestingDepths). Measuring the content this way rather than tracking the delimiters
        // themselves also covers nesting that builds up without any delimiter being reused, e.g.
        // "*a ".repeat(n) + " b*".repeat(n), where each level uses a different pair of runs.
        //
        // Delimiters that can't be matched are left as plain text by the cleanup at the end of this
        // method.

        // find first closer above stackBottom:
        Delimiter closer = lastDelimiter;
        while (closer != null && closer.previous != stackBottom) {
            closer = closer.previous;
        }
        // move forward, looking for closers, and handling each
        while (closer != null) {
            var delimiterProcessor = delimiterProcessors.get(closer.delimiterChar);
            if (!closer.canClose() || delimiterProcessor == null) {
                closer = closer.next;
                continue;
            }

            var searchKey =
                    new DelimiterSearchKey(
                            closer.delimiterChar,
                            // Also distinguish by length of run and whether closer can open.
                            closer.originalLength() % 3 + (closer.canOpen() ? 3 : 0));
            var openerBottom = openerBottoms.get(searchKey);

            char openingDelimiterChar = delimiterProcessor.getOpeningCharacter();

            // Found delimiter closer. Now look back for first matching opener.
            int usedDelims = 0;
            boolean openerFound = false;
            int matchDepth = 0;
            Node createdNode = null;
            Delimiter opener = closer.previous;
            // The depth of the content is monotonically non-decreasing as opener moves further
            // back (the range it would wrap only grows), so instead of rescanning that
            // ever-growing range from scratch for every candidate -- which would make a single
            // closer's search quadratic -- extend a running maximum, scanning each newly-exposed
            // segment once.
            Text scanBoundary = closer.getCloser();
            int contentDepth = 0;
            while (opener != null && opener != stackBottom && opener != openerBottom) {
                if (limitInlineNesting) {
                    contentDepth =
                            Math.max(
                                    contentDepth,
                                    nestingDepthOfSiblings(
                                            opener.getOpener().getNext(), scanBoundary));
                    scanBoundary = opener.getOpener();
                    if (contentDepth >= maxInlineNesting) {
                        // Because the depth only grows as we move further back, no opener can
                        // match anymore.
                        break;
                    }
                }

                if (opener.canOpen() && opener.delimiterChar == openingDelimiterChar) {
                    usedDelims = delimiterProcessor.process(opener, closer);
                    if (usedDelims > 0) {
                        openerFound = true;
                        matchDepth = contentDepth + 1;
                        // The node process() just created is conventionally inserted right after
                        // the opener's innermost remaining character (all built-in and extension
                        // DelimiterProcessors follow this); grab it now, before the character
                        // removal below unlinks that very character.
                        createdNode = opener.getOpener().getNext();
                        break;
                    }
                }
                opener = opener.previous;
            }

            if (!openerFound) {
                // Set lower bound for future searches for openers.
                openerBottoms.put(searchKey, closer.previous);
                if (!closer.canOpen()) {
                    // We can remove a closer that can't be an opener,
                    // once we've seen there's no matching opener:
                    removeDelimiterKeepNode(closer);
                }
                closer = closer.next;
                continue;
            }

            // Remove number of used delimiters nodes.
            for (int i = 0; i < usedDelims; i++) {
                Text delimiter = opener.characters.remove(opener.characters.size() - 1);
                delimiter.unlink();
            }
            for (int i = 0; i < usedDelims; i++) {
                Text delimiter = closer.characters.remove(0);
                delimiter.unlink();
            }

            removeDelimitersBetween(opener, closer);

            if (createdNode != null) {
                recordNestingDepth(createdNode, matchDepth);
            }

            // No delimiter characters left to process, so we can remove delimiter and the now empty
            // node.
            if (opener.length() == 0) {
                removeDelimiterAndNodes(opener);
            }

            if (closer.length() == 0) {
                Delimiter next = closer.next;
                removeDelimiterAndNodes(closer);
                closer = next;
            }
        }

        // remove all delimiters
        while (lastDelimiter != null && lastDelimiter != stackBottom) {
            removeDelimiterKeepNode(lastDelimiter);
        }
    }

    /**
     * Remember how deeply nested a node we just created is, so that anything wrapping it later sees
     * the depth it contributes: an enclosing delimiter pair looks it up via {@link
     * #nestingDepthOfSiblings} (it needs the depth of a range of nodes), an enclosing bracket via
     * the running maximum on {@link Bracket#contentNestingDepth} (it needs the depth of all content
     * since the bracket was opened, so it can avoid looking at the nodes at all).
     */
    private void recordNestingDepth(Node node, int depth) {
        if (!limitInlineNesting) {
            return;
        }
        nestingDepths.put(node, depth);
        if (lastBracket != null && depth > lastBracket.contentNestingDepth) {
            lastBracket.contentNestingDepth = depth;
        }
    }

    // The deepest recorded nesting depth among the siblings starting at first, up to (excluding)
    // end (or to the last sibling if end is null). Only these direct siblings are inspected, not
    // their descendants -- each recorded depth already accounts for its own subtree.
    private int nestingDepthOfSiblings(Node first, Node end) {
        int depth = 0;
        for (var node = first; node != null && node != end; node = node.getNext()) {
            var nodeDepth = nestingDepths.get(node);
            if (nodeDepth != null && nodeDepth > depth) {
                depth = nodeDepth;
            }
        }
        return depth;
    }

    private void removeDelimitersBetween(Delimiter opener, Delimiter closer) {
        Delimiter delimiter = closer.previous;
        while (delimiter != null && delimiter != opener) {
            Delimiter previousDelimiter = delimiter.previous;
            removeDelimiterKeepNode(delimiter);
            delimiter = previousDelimiter;
        }
    }

    /**
     * Remove the delimiter and the corresponding text node. For used delimiters, e.g. `*` in
     * `*foo*`.
     */
    private void removeDelimiterAndNodes(Delimiter delim) {
        removeDelimiter(delim);
    }

    /**
     * Remove the delimiter but keep the corresponding node as text. For unused delimiters such as
     * `_` in `foo_bar`.
     */
    private void removeDelimiterKeepNode(Delimiter delim) {
        removeDelimiter(delim);
    }

    private void removeDelimiter(Delimiter delim) {
        if (delim.previous != null) {
            delim.previous.next = delim.next;
        }
        if (delim.next == null) {
            // top of stack
            lastDelimiter = delim.previous;
        } else {
            delim.next.previous = delim.previous;
        }
    }

    private void mergeChildTextNodes(Node node) {
        // No children, no need for merging
        if (node.getFirstChild() == null) {
            return;
        }

        // Merge adjacent text nodes among the children of `node` and, iteratively, of all its
        // descendants. An explicit stack is used rather than recursion so that deeply nested
        // inline content (e.g. thousands of nested emphasis) cannot overflow the call stack.
        // Each parent's text runs are disjoint from its descendants', so the order in which
        // parents are processed does not affect the result.
        Deque<Node> parents = new ArrayDeque<>();
        parents.addLast(node);
        while (!parents.isEmpty()) {
            mergeTextNodesInclusive(parents.removeLast(), parents);
        }
    }

    private void mergeTextNodesInclusive(Node parent, Deque<Node> parents) {
        Text first = null;
        Text last = null;
        int length = 0;

        Node node = parent.getFirstChild();
        Node toNode = parent.getLastChild();
        while (node != null) {
            if (node instanceof Text) {
                Text text = (Text) node;
                if (first == null) {
                    first = text;
                }
                length += text.getLiteral().length();
                last = text;
            } else {
                mergeIfNeeded(first, last, length);
                first = null;
                last = null;
                length = 0;

                // Defer this child's own children to the outer loop instead of recursing.
                if (node.getFirstChild() != null) {
                    parents.addLast(node);
                }
            }
            if (node == toNode) {
                break;
            }
            node = node.getNext();
        }

        mergeIfNeeded(first, last, length);
    }

    private void mergeIfNeeded(Text first, Text last, int textLength) {
        if (first != null && last != null && first != last) {
            StringBuilder sb = new StringBuilder(textLength);
            sb.append(first.getLiteral());
            BitSet unescapedDelimiters = first.getUnescapedDelimiters();
            SourceSpans sourceSpans = null;
            if (includeSourceSpans) {
                sourceSpans = new SourceSpans();
                sourceSpans.addAll(first.getSourceSpans());
            }
            Node node = first.getNext();
            Node stop = last.getNext();
            while (node != stop) {
                Text text = (Text) node;
                BitSet unescaped = text.getUnescapedDelimiters();
                for (int i = unescaped.nextSetBit(0); i >= 0; i = unescaped.nextSetBit(i + 1)) {
                    unescapedDelimiters.set(sb.length() + i);
                }
                sb.append(text.getLiteral());
                if (sourceSpans != null) {
                    sourceSpans.addAll(node.getSourceSpans());
                }

                Node unlink = node;
                node = node.getNext();
                unlink.unlink();
            }
            String literal = sb.toString();
            first.setLiteral(literal);
            first.setUnescapedDelimiters(unescapedDelimiters);
            if (sourceSpans != null) {
                first.setSourceSpans(sourceSpans.getSourceSpans());
            }
        }
    }

    private static class DelimiterSearchKey {
        private char delimiterChar;
        private int caseNumber;

        private DelimiterSearchKey(char delimiterChar, int caseNumber) {
            this.delimiterChar = delimiterChar;
            this.caseNumber = caseNumber;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof DelimiterSearchKey)) return false;
            DelimiterSearchKey that = (DelimiterSearchKey) o;
            return delimiterChar == that.delimiterChar && caseNumber == that.caseNumber;
        }

        @Override
        public int hashCode() {
            return Objects.hash(delimiterChar, caseNumber);
        }
    }

    private static class DelimiterData {

        final List<Text> characters;
        final boolean canClose;
        final boolean canOpen;

        DelimiterData(List<Text> characters, boolean canOpen, boolean canClose) {
            this.characters = characters;
            this.canOpen = canOpen;
            this.canClose = canClose;
        }
    }

    /** A destination and optional title for a link or image. */
    private static class DestinationTitle {
        final String destination;
        final String title;

        public DestinationTitle(String destination, String title) {
            this.destination = destination;
            this.title = title;
        }
    }

    private static class LinkInfoImpl implements LinkInfo {

        private final Text marker;
        private final Text openingBracket;
        private final Position textStart;
        private final Position textEnd;
        private String text;
        private final String label;
        private final String destination;
        private final String title;
        private final Position afterTextBracket;

        private LinkInfoImpl(
                Text marker,
                Text openingBracket,
                Position textStart,
                Position textEnd,
                String label,
                String destination,
                String title,
                Position afterTextBracket) {
            this.marker = marker;
            this.openingBracket = openingBracket;
            this.textStart = textStart;
            this.textEnd = textEnd;
            this.label = label;
            this.destination = destination;
            this.title = title;
            this.afterTextBracket = afterTextBracket;
        }

        @Override
        public Text marker() {
            return marker;
        }

        @Override
        public Text openingBracket() {
            return openingBracket;
        }

        @Override
        public String text(Scanner scanner) {
            // Inline links don't need the source text unless a custom processor requests it.
            // Copying it eagerly for each nested image would take quadratic time.
            if (text == null) {
                text = scanner.getSource(textStart, textEnd).getContent();
            }
            return text;
        }

        @Override
        public String label() {
            return label;
        }

        @Override
        public String destination() {
            return destination;
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public Position afterTextBracket() {
            return afterTextBracket;
        }
    }
}

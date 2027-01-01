package com.project.knowledgegraph.resource.service;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The article of a web page, without the menus, link lists and buttons around it. Headings, paragraphs, lists, tables
 * and code are blocks with a blank line between them, so that the text can be split where its subject changes.
 */
public final class WebPageText {

    private static final String NOT_CONTENT = "script, style, noscript, template, nav, footer, aside, form, select, svg, iframe, dialog, "
            + "[role=navigation], [role=banner], [role=contentinfo], [role=complementary], [role=search], [role=dialog], "
            + "[hidden], [aria-hidden=true], "
            // Navigation sidebars, breadcrumbs, TOCs, cookie banners, ads
            + "[class*=sidebar], [id*=sidebar], [class*=navbar], [id*=navbar], [class*=breadcrumb], [class*=toc], [id*=toc], "
            + "[class*=advert], [id*=advert], [class*=cookie], .left-menu, .right-bar, .chapters, .chapter-list, .tutorial-toc, "
            // MediaWiki: edit links, notices, footnotes and literature
            + "sup.reference, .mw-editsection, .navbox, .ambox, .hatnote, .shortdescription, .reflist, .refbegin, .references, .printfooter, #siteSub";
    private static final Set<String> BLOCKS = Set.of("address", "article", "blockquote", "center", "dd", "details", "div", "dl", "dt",
            "fieldset", "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "main", "ol", "p", "pre", "section",
            "summary", "table", "ul");
    /** Labels of controls that some pages do not mark as such */
    private static final Set<String> CONTROLS = Set.of("advertisement", "advertisements", "print page", "previous", "next", "previous next",
            "print page previous next advertisements", "previous page", "next page",
            "close", "share", "copy", "edit", "comment", "comments", "table of contents", "skip to content", "back to top");
    /** Share of a block's text that is links, from which it is a menu */
    private static final double MENU_LINK_SHARE = 0.6;
    private static final int MENU_MIN_LINKS = 3;
    /** Fewer words than this and the page was not understood: take all of its text instead */
    private static final int MIN_WORDS = 30;

    private WebPageText() {}

    public static String of(Document page) {
        if (page.body() == null) return page.text().trim();
        Element body = page.body().clone();
        body.select(NOT_CONTENT).remove();
        // Buttons are controls, but the questions of an FAQ that folds are often buttons too
        body.select("button").stream().filter(b -> !b.text().endsWith("?")).forEach(Node::remove);
        body.select("button").tagName("h4");
        body.select("header").stream().filter(h -> h.closest("article, main") == null).forEach(Node::remove);
        removeMenus(body);

        List<String> blocks = new ArrayList<>();
        collect(contentRoot(body), blocks);
        Element title = body.selectFirst("h1");
        String text = String.join("\n\n", blocks.subList(start(blocks, title == null ? "" : title.text()), blocks.size()));
        return words(text) >= MIN_WORDS ? text : body.text().trim();
    }

    /** The element that is marked as the content, if it has most of the text. */
    private static Element contentRoot(Element body) {
        int all = body.text().length();
        return body.select("article, main, [role=main], [itemprop=articleBody]").stream()
                .filter(e -> e.text().length() * 2 >= all)
                // the innermost one: a page may wrap its article and the comments in one main element
                .reduce((outer, inner) -> inner)
                .orElse(body);
    }

    /** From the inside out: an element around a long menu and a short article is not a menu once the menu is gone. */
    private static void removeMenus(Element root) {
        for (Element child : new ArrayList<>(root.children())) {
            removeMenus(child);
            if (isBlock(child) && isMenu(child)) child.remove();
        }
    }

    /** The first main heading, if hardly anything comes before it: the bars above a title are not part of the text. */
    private static int start(List<String> blocks, String title) {
        int at = title.isBlank() ? -1 : blocks.indexOf(title);
        if (at <= 0) return 0;
        int before = blocks.subList(0, at).stream().mapToInt(WebPageText::words).sum();
        return before * 10 <= blocks.stream().mapToInt(WebPageText::words).sum() ? at : 0;
    }

    private static boolean isMenu(Element block) {
        Elements links = block.select("a[href]");
        int text = block.text().length();
        if (links.isEmpty() || text == 0) return false;
        int linked = links.stream().mapToInt(a -> a.text().length()).sum();
        double share = (double) linked / text;
        long sentenceStops = block.text().chars().filter(ch -> ch == '.' || ch == '?' || ch == '!').count();
        // A single link that is all of its block ("Next chapter") is navigation too, unless it is a heading;
        // also catch link-heavy TOC/sidebar blocks whose non-link section headers dilute share slightly below 0.6.
        return share >= MENU_LINK_SHARE && links.size() >= MENU_MIN_LINKS
                || links.size() >= 6 && share >= 0.42 && sentenceStops <= 1
                || share > 0.95 && !isHeading(block) && block.select("h1, h2, h3, h4, h5, h6").isEmpty();
    }

    private static void collect(Element element, List<String> blocks) {
        StringBuilder inline = new StringBuilder();
        for (Node node : element.childNodes()) {
            if (node instanceof TextNode text) {
                inline.append(text.text());
            } else if (node instanceof Element child) {
                if (child.tagName().equals("br")) {
                    inline.append('\n');
                } else if (!isBlock(child) && child.select(String.join(",", BLOCKS)).isEmpty()) {
                    inline.append(child.text().isEmpty() ? " " : spaced(child));
                } else {
                    flush(inline, blocks);
                    collectBlock(child, blocks);
                }
            }
        }
        flush(inline, blocks);
    }

    private static void collectBlock(Element block, List<String> blocks) {
        switch (block.tagName()) {
            case "pre" -> add(block.wholeText().strip(), blocks);
            case "ul", "ol" -> list(block, blocks);
            case "table" -> table(block, blocks);
            default -> collect(block, blocks);
        }
    }

    private static void list(Element list, List<String> blocks) {
        List<String> lines = new ArrayList<>();
        for (Element item : list.children()) {
            // An item with paragraphs or code of its own is a text of several blocks
            if (item.select("pre, table, h1, h2, h3, h4, h5, h6").isEmpty()) {
                if (!item.text().isBlank()) lines.add("• " + item.text().trim());
            } else {
                add(String.join("\n", lines), blocks);
                lines.clear();
                collect(item, blocks);
            }
        }
        add(String.join("\n", lines), blocks);
    }

    private static void table(Element table, List<String> blocks) {
        // Tables that only lay out the page hold paragraphs or other tables
        if (!table.select("table table, pre, h1, h2, h3").isEmpty()) {
            for (Element cell : table.select("> tbody > tr > td, > tr > td, > tbody > tr > th")) collect(cell, blocks);
            return;
        }
        List<String> rows = table.select("tr").stream()
                .map(row -> String.join(" | ", row.select("> th, > td").eachText()))
                .filter(row -> !row.isBlank())
                .toList();
        add(String.join("\n", rows), blocks);
    }

    private static void flush(StringBuilder inline, List<String> blocks) {
        String text = inline.toString().replaceAll("[ \\t\\u00a0]+", " ").replaceAll(" ?\\n ?", "\n").trim();
        inline.setLength(0);
        add(text, blocks);
    }

    private static void add(String text, List<String> blocks) {
        String clean = text
                .replaceAll("(?i)\\bPrint Page\\s+Previous\\s+Next\\s+Advertisements\\b", " ")
                .replaceAll("(?i)\\b(?:Print Page|Previous Next|Previous Page|Next Page|Advertisements?)\\s*$", "")
                .trim();
        String label = clean.toLowerCase(Locale.ROOT);
        if (clean.isBlank() || CONTROLS.contains(label) || label.matches("last updated\\b.{0,30}")) return;
        // Drop flat unpunctuated nav/sidebar link dumps (e.g. 25+ title words with no sentence punctuation)
        if (words(clean) >= 25 && !clean.contains("\n") && !clean.matches("(?s).*\\S[.?!:;](?:\\s|$).*")) {
            return;
        }
        blocks.add(clean.replaceAll("\\n\\s*\\n+", "\n"));
    }

    private static String spaced(Element inline) {
        String raw = inline.wholeText();
        return (raw.startsWith(" ") || raw.startsWith("\n") ? " " : "") + inline.text() + (raw.endsWith(" ") || raw.endsWith("\n") ? " " : "");
    }

    private static boolean isBlock(Element e) {
        return BLOCKS.contains(e.tagName());
    }

    private static boolean isHeading(Element e) {
        return e.tagName().matches("h[1-6]");
    }

    private static int words(String text) {
        return text.isBlank() ? 0 : text.trim().split("\\s+").length;
    }
}

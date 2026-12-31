package com.project.knowledgegraph.resource.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The text of an uploaded file, page by page. Paragraphs, headings, lists and tables are blocks with a blank line
 * between them, so that the text can be split where its subject changes.
 */
public final class DocumentText {

    private static final String BLOCK_END = "\n\n";

    private DocumentText() {}

    public static List<String> pages(Path file, String extension) throws IOException {
        return switch (extension) {
            case "pdf" -> pdf(file);
            case "txt", "md" -> List.of(Files.readString(file, StandardCharsets.UTF_8));
            case "docx" -> docx(file);
            case "pptx" -> pptx(file);
            default -> throw new IOException("Unsupported file extension: " + extension);
        };
    }

    private static List<String> pdf(Path file) throws IOException {
        try (PDDocument document = PDDocument.load(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            // PDFBox sees paragraphs by their distance and indentation, but does not separate them by default
            stripper.setParagraphEnd("\n");
            List<String> pages = new ArrayList<>();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pages.add(stripper.getText(document));
            }
            return pages;
        }
    }

    private static List<String> docx(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file); XWPFDocument document = new XWPFDocument(in)) {
            StringBuilder text = new StringBuilder();
            boolean inList = false;
            for (IBodyElement element : document.getBodyElements()) {
                String block = "";
                boolean item = false;
                if (element instanceof XWPFParagraph paragraph) {
                    item = paragraph.getNumID() != null && !isHeading(paragraph);
                    block = (item ? "• " : "") + paragraph.getText().trim();
                } else if (element instanceof XWPFTable table) {
                    block = table.getRows().stream()
                            .map(row -> row.getTableCells().stream().map(XWPFTableCell::getText).map(String::trim).collect(Collectors.joining(" | ")))
                            .collect(Collectors.joining("\n"));
                }
                if (block.isBlank() || block.equals("• ")) continue;
                if (!text.isEmpty()) text.append(item && inList ? "\n" : BLOCK_END);
                text.append(block);
                inList = item;
            }
            return List.of(text.toString());
        }
    }

    private static boolean isHeading(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        return style != null && style.toLowerCase().startsWith("heading");
    }

    private static List<String> pptx(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file); XMLSlideShow show = new XMLSlideShow(in)) {
            List<String> pages = new ArrayList<>();
            for (XSLFSlide slide : show.getSlides()) {
                List<String> blocks = new ArrayList<>();
                for (XSLFShape shape : slide.getShapes()) {
                    if (!(shape instanceof XSLFTextShape text) || text.getText() == null || text.getText().isBlank()) continue;
                    Placeholder kind = text.getTextType();
                    if (kind == Placeholder.SLIDE_NUMBER || kind == Placeholder.FOOTER || kind == Placeholder.DATETIME) continue;
                    if (kind == Placeholder.TITLE || kind == Placeholder.CENTERED_TITLE) blocks.add(0, text.getText().trim());
                    else blocks.add(text.getText().trim());
                }
                pages.add(String.join(BLOCK_END, blocks));
            }
            return pages;
        }
    }
}

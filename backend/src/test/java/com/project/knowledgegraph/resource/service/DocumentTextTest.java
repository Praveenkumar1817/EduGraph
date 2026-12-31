package com.project.knowledgegraph.resource.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DocumentTextTest {

    @TempDir Path folder;

    @Test
    void pdfParagraphsAreSeparated() throws Exception {
        Path file = folder.resolve("notes.pdf");
        try (PDDocument pdf = new PDDocument()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream out = new PDPageContentStream(pdf, page)) {
                int y = 700;
                for (String line : new String[]{"A mutex protects a section", "that only one thread may enter.", "", "", "A monitor holds data", "and its procedures."}) {
                    if (!line.isEmpty()) {
                        out.beginText();
                        out.setFont(PDType1Font.HELVETICA, 12);
                        out.newLineAtOffset(72, y);
                        out.showText(line);
                        out.endText();
                    }
                    y -= 14;
                }
            }
            pdf.save(file.toFile());
        }
        String[] blocks = DocumentText.pages(file, "pdf").get(0).strip().split("\\r?\\n\\s*\\r?\\n");
        assertEquals(2, blocks.length);
        assertTrue(blocks[1].startsWith("A monitor"));
    }

    @Test
    void wordParagraphsAndTablesAreSeparated() throws Exception {
        Path file = folder.resolve("notes.docx");
        try (XWPFDocument word = new XWPFDocument(); OutputStream out = Files.newOutputStream(file)) {
            word.createParagraph().createRun().setText("Mutex");
            word.createParagraph().createRun().setText("A mutex protects a section.");
            XWPFTable table = word.createTable(1, 2);
            table.getRow(0).getCell(0).setText("Lock");
            table.getRow(0).getCell(1).setText("One thread");
            word.write(out);
        }
        assertEquals(List.of("Mutex\n\nA mutex protects a section.\n\nLock | One thread"), DocumentText.pages(file, "docx"));
    }

    @Test
    void slidesStartWithTheirTitle() throws Exception {
        Path file = folder.resolve("slides.pptx");
        try (XMLSlideShow show = new XMLSlideShow(); OutputStream out = Files.newOutputStream(file)) {
            XSLFSlide slide = show.createSlide(show.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT));
            slide.getPlaceholder(0).setText("Semaphores");
            assertEquals(Placeholder.TITLE, slide.getPlaceholder(0).getTextType());
            slide.getPlaceholder(1).setText("wait and signal");
            show.write(out);
        }
        assertTrue(DocumentText.pages(file, "pptx").get(0).startsWith("Semaphores\n\nwait and signal"));
    }

    @Test
    void aWebPageIsReadWithoutItsMenus() {
        String text = WebPageText.of(Jsoup.parse("""
                <body><div class="wrap">
                  <div class="menu"><ul><li><a href="/a">Process Schedulers</a></li><li><a href="/b">Thrashing</a></li><li><a href="/c">Paging</a></li></ul></div>
                  <div><h1>Deadlock</h1>
                    <p>A deadlock is a state in which <a href="/p">processes</a> wait for each other, and none of them can go on with its work.</p>
                    <ul><li>Hold and wait</li><li>Circular <b>wait</b></li></ul>
                    <h3><button>What is a mutex?</button></h3><p>A lock that one thread holds at a time, so that others wait.</p>
                    <pre>lock(m);
                unlock(m);</pre>
                    <button>Share</button><div><a href="/n">Next Page</a></div><p>Advertisements</p>
                  </div></div></body>"""));
        assertEquals("""
                Deadlock

                A deadlock is a state in which processes wait for each other, and none of them can go on with its work.

                • Hold and wait
                • Circular wait

                What is a mutex?

                A lock that one thread holds at a time, so that others wait.

                lock(m);
                unlock(m);""", text);
    }

    @Test
    void numberedRunningHeadsAreRemovedAndSentencesAreNotCutByAPage() {
        List<String> pages = PdfProcessingService.cleanExtractedPages(List.of(
                "OS Notes | Page 1\n\nA mutex protects a section that only one thread at a time is allowed to enter, so that\nshared data stays correct.\n\nA semaphore counts",
                "OS Notes | Page 2\n\nthe free resources. It has two operations.\n\nlock(m);\nunlock(m);",
                "OS Notes | Page 3\n\nMonitors come last."), "OS");
        assertEquals("A mutex protects a section that only one thread at a time is allowed to enter, so that shared data stays correct.\n\nA semaphore counts the free resources.", pages.get(0));
        assertEquals("It has two operations.\n\nlock(m);\nunlock(m);", pages.get(1));
        assertEquals("Monitors come last.", pages.get(2));
    }
}

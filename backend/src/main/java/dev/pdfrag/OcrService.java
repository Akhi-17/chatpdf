
package dev.pdfrag;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class OcrService {

    private final String tesseractPath;
    private final String tessdataPath;

    public OcrService(
            @Value("${app.ocr.tesseract-executable}") String tesseractPath,
            @Value("${app.ocr.tesseract-data-path}") String tessdataPath) {

        this.tesseractPath = tesseractPath;
        this.tessdataPath = tessdataPath;
    }

    public List<String> extractPages(byte[] pdfBytes) throws IOException {

        List<String> extractedPages = new ArrayList<>();

        Path imageFile = Files.createTempFile("pdf-page-", ".png");
        Path outputFile = Files.createTempFile("ocr-output-", ".txt");
        Path errorFile = Files.createTempFile("ocr-error-", ".txt");

        try (PDDocument pdf = Loader.loadPDF(pdfBytes)) {

            PDFRenderer renderer = new PDFRenderer(pdf);
            int totalPages = pdf.getNumberOfPages();

            System.out.println("Starting OCR for " + totalPages + " pages.");

            for (int i = 0; i < totalPages; i++) {

                long pageStart = System.currentTimeMillis();

                System.out.println(
                        "OCR processing page " + (i + 1) + "/" + totalPages);

                BufferedImage image =
                        renderer.renderImageWithDPI(i, 200);

                try {
                    boolean imageWritten =
                            ImageIO.write(image, "png", imageFile.toFile());

                    if (!imageWritten) {
                        throw new IOException("Could not write PDF page image.");
                    }
                } finally {
                    image.flush();
                }

                // Clear output from the previous page.
                Files.deleteIfExists(outputFile);
                Files.deleteIfExists(errorFile);

                ProcessBuilder builder = new ProcessBuilder(
                        tesseractPath,
                        imageFile.toAbsolutePath().toString(),
                        "stdout",
                        "--tessdata-dir",
                        tessdataPath,
                        "-l", "eng",
                        "--psm", "3"
                );

                builder.redirectOutput(outputFile.toFile());
                builder.redirectError(errorFile.toFile());

                Process process = builder.start();

                boolean completed;

                try {
                    completed = process.waitFor(5, TimeUnit.MINUTES);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    process.destroyForcibly();

                    throw new IOException(
                            "OCR interrupted on page " + (i + 1), e);
                }

                if (!completed) {
                    process.destroyForcibly();

                    throw new IOException(
                            "OCR timed out on page " + (i + 1));
                }

                if (process.exitValue() != 0) {
                    String error = Files.exists(errorFile)
                            ? Files.readString(errorFile, StandardCharsets.UTF_8)
                            : "Unknown Tesseract error";

                    throw new IOException(
                            "Tesseract failed on page " + (i + 1)
                                    + ": " + error);
                }

                String text = Files.exists(outputFile)
                        ? Files.readString(outputFile, StandardCharsets.UTF_8)
                        : "";

                extractedPages.add(text);

                System.out.println(
                        "Completed page " + (i + 1) + "/" + totalPages
                                + " in "
                                + (System.currentTimeMillis() - pageStart)
                                + " ms");
            }

            System.out.println("OCR completed for all " + totalPages + " pages.");

            return extractedPages;

        } finally {
            Files.deleteIfExists(imageFile);
            Files.deleteIfExists(outputFile);
            Files.deleteIfExists(errorFile);
        }
    }
}

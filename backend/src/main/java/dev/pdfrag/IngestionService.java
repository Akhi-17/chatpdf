
package dev.pdfrag;

import org.springframework.ai.document.Document;
import org.springframework.ai.reader.ExtractedTextFormatter;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class IngestionService {

    private final VectorStore vectorStore;
    private final JdbcClient jdbc;
    private final OcrService ocrService;

    public IngestionService(
            VectorStore vectorStore,
            JdbcClient jdbc,
            OcrService ocrService) {

        this.vectorStore = vectorStore;
        this.jdbc = jdbc;
        this.ocrService = ocrService;
    }

    // Upload and process PDF
    public DocumentInfo ingest(MultipartFile file, String userId)
            throws IOException {

        long totalStart = System.currentTimeMillis();

        String docId = UUID.randomUUID().toString();

        String filename = file.getOriginalFilename() == null
                ? "document.pdf"
                : file.getOriginalFilename();

        if (file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Uploaded file is empty."
            );
        }

        if (!filename.toLowerCase().endsWith(".pdf")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only PDF files are supported."
            );
        }

        System.out.println("==================================");
        System.out.println("Starting document ingestion: " + filename);

        byte[] pdfBytes = file.getBytes();

        System.out.println(
                "PDF size: " + (pdfBytes.length / (1024 * 1024)) + " MB");

        // Step 1: Extract selectable PDF text
        long extractionStart = System.currentTimeMillis();

        var resource = new ByteArrayResource(pdfBytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };

        var config = PdfDocumentReaderConfig.builder()
                .withPageExtractedTextFormatter(
                        ExtractedTextFormatter.builder().build())
                .withPagesPerDocument(1)
                .build();

        List<Document> pages =
                new PagePdfDocumentReader(resource, config).get();

        int totalPageCount = pages.size();

        boolean noExtractedText = pages.isEmpty()
                || pages.stream().allMatch(document ->
                document.getText() == null
                        || document.getText().isBlank()
        );

        System.out.println(
                "PDF text extraction completed in "
                        + (System.currentTimeMillis() - extractionStart)
                        + " ms");

        // Step 2: OCR fallback for scanned PDFs
        if (noExtractedText) {

            System.out.println(
                    "No selectable text found. Starting OCR...");

            long ocrStart = System.currentTimeMillis();

            List<String> ocrTexts =
                    ocrService.extractPages(pdfBytes);

            List<Document> ocrPages = new ArrayList<>();

            totalPageCount = ocrTexts.size();

            for (int i = 0; i < ocrTexts.size(); i++) {

                String extractedText = ocrTexts.get(i);

                if (extractedText != null
                        && !extractedText.isBlank()) {

                    Document pageDocument = new Document(
                            extractedText,
                            Map.of("page", i + 1)
                    );

                    ocrPages.add(pageDocument);
                }
            }

            pages = ocrPages;

            System.out.println(
                    "OCR completed in "
                            + (System.currentTimeMillis() - ocrStart)
                            + " ms");
        }

        // Step 3: Reject PDFs without readable text
        if (pages.isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "No readable text found in this PDF, even after OCR."
            );
        }

        System.out.println("Pages with readable text: " + pages.size());

        // Step 4: Split text into chunks
        long chunkStart = System.currentTimeMillis();

        List<Document> chunks = TokenTextSplitter.builder()
                .withChunkSize(600)
                .build()
                .apply(pages);

        System.out.println(
                "Created " + chunks.size() + " chunks in "
                        + (System.currentTimeMillis() - chunkStart) + " ms");

        // Step 5: Add metadata to every chunk
        for (Document chunk : chunks) {

            chunk.getMetadata().put("docId", docId);
            chunk.getMetadata().put("ownerId", userId);
            chunk.getMetadata().put("filename", filename);
        }

        // Step 6: Generate embeddings and store in pgvector
        long embeddingStart = System.currentTimeMillis();

        System.out.println(
                "Starting embedding generation and vector storage...");

        vectorStore.add(chunks);

        System.out.println(
                "Vector storage completed in "
                        + (System.currentTimeMillis() - embeddingStart)
                        + " ms");

        // Step 7: Save document information
        long databaseStart = System.currentTimeMillis();

        jdbc.sql("""
                INSERT INTO documents
                (id, user_id, filename, pages, chunks)
                VALUES (?, ?, ?, ?, ?)
                """)
                .params(
                        docId,
                        userId,
                        filename,
                        totalPageCount,
                        chunks.size()
                )
                .update();

        System.out.println(
                "Document record saved in "
                        + (System.currentTimeMillis() - databaseStart)
                        + " ms");

        System.out.println(
                "Total ingestion time: "
                        + (System.currentTimeMillis() - totalStart)
                        + " ms");

        System.out.println(
                "Document ingestion completed: " + filename);
        System.out.println("==================================");

        return new DocumentInfo(
                docId,
                filename,
                totalPageCount,
                chunks.size(),
                OffsetDateTime.now()
        );
    }

    // Get all documents belonging to a user
    public List<DocumentInfo> list(String userId) {

        return jdbc.sql("""
                SELECT id, filename, pages, chunks, uploaded_at
                FROM documents
                WHERE user_id = ?
                ORDER BY uploaded_at DESC
                """)
                .param(userId)
                .query((rs, rowNum) ->
                        new DocumentInfo(
                                rs.getString("id"),
                                rs.getString("filename"),
                                rs.getInt("pages"),
                                rs.getInt("chunks"),
                                rs.getObject(
                                        "uploaded_at",
                                        OffsetDateTime.class
                                )
                        )
                )
                .list();
    }

    // Delete a document belonging to a user
    public void delete(String docId, String userId) {

        var filter = new FilterExpressionBuilder()
                .and(
                        new FilterExpressionBuilder()
                                .eq("docId", docId),
                        new FilterExpressionBuilder()
                                .eq("ownerId", userId)
                )
                .build();

        vectorStore.delete(filter);

        jdbc.sql("""
                DELETE FROM documents
                WHERE id = ? AND user_id = ?
                """)
                .params(docId, userId)
                .update();
    }
}

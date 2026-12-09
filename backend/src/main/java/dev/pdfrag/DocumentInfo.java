package dev.pdfrag;

import java.time.OffsetDateTime;

public record DocumentInfo(String id, String filename, int pages, int chunks, OffsetDateTime uploadedAt) {}

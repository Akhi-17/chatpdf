package dev.pdfrag;

import java.util.List;

public record ChatRequest(String question, List<String> documentIds, String conversationId) {}

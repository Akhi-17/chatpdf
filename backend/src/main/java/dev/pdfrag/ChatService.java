package dev.pdfrag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;

import reactor.core.publisher.Flux;

import java.util.*;

@Service
public class ChatService {

 private static final String SYSTEM = """
            You are a careful document assistant.
            Answer using only the numbered source passages supplied below.

            The user may call the uploaded file a PDF, document,
            file, report, notes, or book; treat these as equivalent.

            If the request asks what the document is about,
            to tell something about it, explain the file,
            or summarize it, provide a useful overview.

            Identify its subject, purpose, main topics,
            key findings and important details represented
            in the passages.

            Do not ask the user to say 'PDF'.

            Cite factual claims with passage numbers
            such as [1] or [2][3].

            If the passages do not support a detail,
            say so. Never invent facts.

            Sources:
            {context}
            """;

 private static final String NOT_FOUND =
         "I couldn't find enough relevant text in the selected documents. "
                 + "Try selecting the document or asking about a specific topic. "
                 + "If this is a scanned PDF, it may need OCR.";

 private final ChatClient chatClient;
 private final VectorStore vectorStore;
 private final ObjectMapper json = new ObjectMapper();

 @Value("${app.retrieval.top-k}")
 private int topK;

 @Value("${app.retrieval.summary-top-k}")
 private int summaryTopK;

 @Value("${app.retrieval.similarity-threshold}")
 private double threshold;

 public ChatService(
         ChatClient chatClient,
         VectorStore vectorStore
 ) {
  this.chatClient = chatClient;
  this.vectorStore = vectorStore;
 }

 public Flux<ServerSentEvent<String>> stream(
         ChatRequest req,
         String userId
 ) {

  // Validate the user's question
  if (req.question() == null || req.question().isBlank()) {
   return Flux.just(
           event("error", Map.of(
                   "message", "Question is required."
           ))
   );
  }

  // Identify whether the user wants a summary
  boolean summary = isSummary(req.question());

  int limit = summary ? summaryTopK : topK;

  // Improve retrieval for summary-related questions
  String retrievalQuery = summary
          ? "document overview purpose subject main topics "
          + "key ideas important concepts findings "
          + "conclusions summary " + req.question()
          : req.question();

  // Restrict retrieval to the authenticated user's documents
  var builder = new FilterExpressionBuilder();

  var filter = builder.eq("ownerId", userId);

  // Restrict retrieval to selected documents
  if (req.documentIds() != null
          && !req.documentIds().isEmpty()) {

   filter = builder.and(
           filter,
           builder.in(
                   "docId",
                   req.documentIds().toArray()
           )
   );
  }

  // Build the vector search request
  SearchRequest searchRequest = SearchRequest.builder()
          .query(retrievalQuery)
          .topK(limit)
          .similarityThreshold(
                  summary
                          ? Math.min(threshold, 0.12)
                          : threshold
          )
          .filterExpression(filter.build())
          .build();

  // Retrieve relevant document chunks
  List<Document> hits =
          vectorStore.similaritySearch(searchRequest);

  // Handle missing relevant content
  if (hits.isEmpty()) {
   return Flux.just(
           event("token", Map.of("t", NOT_FOUND)),
           event("done", Map.of())
   );
  }

  // Prepare context and source information
  StringBuilder context = new StringBuilder();

  List<Map<String, Object>> sources = new ArrayList<>();

  for (int i = 0; i < hits.size(); i++) {

   Document document = hits.get(i);

   int index = i + 1;

   Object page = document.getMetadata()
           .get("page_number");

   Object filename = document.getMetadata()
           .get("filename");

   context.append("[")
           .append(index)
           .append("] (")
           .append(filename)
           .append(", page ")
           .append(page)
           .append(")\n")
           .append(document.getText())
           .append("\n\n");

   Map<String, Object> source = new LinkedHashMap<>();

   source.put("index", index);
   source.put("docId",
           document.getMetadata().get("docId"));
   source.put("filename", filename);
   source.put("page", page);
   source.put("snippet", document.getText());

   sources.add(source);
  }

  // Create or reuse a conversation ID
  String conversationId = req.conversationId() == null
          ? UUID.randomUUID().toString()
          : req.conversationId();

  // Isolate conversation memory between users
  String memoryId = userId + ":" + conversationId;

  // Generate and stream the AI response
  Flux<ServerSentEvent<String>> tokens = chatClient
          .prompt()
          .system(system -> system
                  .text(SYSTEM)
                  .param("context", context.toString()))
          .user(req.question())
          .advisors(advisor -> advisor.param(
                  ChatMemory.CONVERSATION_ID,
                  memoryId
          ))
          .stream()
          .content()
          .map(token -> event(
                  "token",
                  Map.of("t", token)
          ));

  // Send sources, response tokens and completion event
  return Flux.concat(
          Flux.just(event("sources", sources)),
          tokens,
          Flux.just(event("done", Map.of()))
  ).onErrorResume(error ->
          Flux.just(
                  event("error", Map.of(
                          "message",
                          String.valueOf(error.getMessage())
                  ))
          )
  );
 }

 // Detect summary-related questions
 private boolean isSummary(String question) {

  String text = question.toLowerCase(Locale.ROOT);

  return text.matches(
          ".*\\b(tell me something|tell me about|"
                  + "what is this|what's this|what does this|"
                  + "describe|overview|summari[sz]e|summary|"
                  + "main idea|about this|"
                  + "explain this (file|document|pdf))\\b.*"
  ) || (
          text.matches(".*\\b(document|pdf|file)\\b.*")
                  && text.matches(
                  ".*\\b(about|contains|content|"
                          + "overview|explain)\\b.*"
          )
  );
 }

 // Convert response data into a Server-Sent Event
 private ServerSentEvent<String> event(
         String name,
         Object payload
 ) {
  try {
   return ServerSentEvent.<String>builder()
           .event(name)
           .data(json.writeValueAsString(payload))
           .build();

  } catch (JsonProcessingException e) {
   throw new IllegalStateException(e);
  }
 }
}
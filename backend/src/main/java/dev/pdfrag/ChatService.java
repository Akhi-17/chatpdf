package dev.pdfrag;
import com.fasterxml.jackson.core.JsonProcessingException; import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient; import org.springframework.ai.chat.memory.ChatMemory; import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest; import org.springframework.ai.vectorstore.VectorStore; import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value; import org.springframework.http.codec.ServerSentEvent; import org.springframework.stereotype.Service; import reactor.core.publisher.Flux;
import java.util.*; @Service public class ChatService {
 private static final String SYSTEM="""
 You are a careful document assistant. Answer using only the numbered source passages supplied below.
 The user may call the uploaded file a PDF, document, file, report, notes, or book; treat these as equivalent.
 If the request asks what the document is about, to tell something about it, explain the file, or summarize it, provide a useful overview: identify its subject, purpose, main topics, key findings and important details represented in the passages. Do not ask the user to say 'PDF'.
 Cite factual claims with passage numbers such as [1] or [2][3]. If the passages do not support a detail, say so. Never invent facts.

 Sources:
 {context}
 """;
 private static final String NOT_FOUND="I couldn't find enough relevant text in the selected documents. Try selecting the document or asking about a specific topic. If this is a scanned PDF, it may need OCR.";
 private final ChatClient chatClient; private final VectorStore vectorStore; private final ObjectMapper json=new ObjectMapper();
 @Value("${app.retrieval.top-k}") private int topK; @Value("${app.retrieval.summary-top-k}") private int summaryTopK; @Value("${app.retrieval.similarity-threshold}") private double threshold;
 public ChatService(ChatClient chatClient,VectorStore vectorStore){this.chatClient=chatClient;this.vectorStore=vectorStore;}
 public Flux<ServerSentEvent<String>> stream(ChatRequest req,String userId){
  if(req.question()==null||req.question().isBlank()) return Flux.just(event("error",Map.of("message","Question is required.")));
  boolean summary=isSummary(req.question()); int limit=summary?summaryTopK:topK;
  String retrievalQuery=summary?"document overview purpose subject main topics key ideas important concepts findings conclusions summary "+req.question():req.question();
  var b=new FilterExpressionBuilder(); var filter=b.eq("ownerId",userId);
  if(req.documentIds()!=null&&!req.documentIds().isEmpty()) filter=b.and(filter,b.in("docId",req.documentIds().toArray()));
  var search=SearchRequest.builder().query(retrievalQuery).topK(limit).similarityThreshold(summary?Math.min(threshold,0.12):threshold).filterExpression(filter.build());
  List<Document> hits=vectorStore.similaritySearch(search.build());
  if(hits.isEmpty()) return Flux.just(event("token",Map.of("t",NOT_FOUND)),event("done",Map.of()));
  StringBuilder context=new StringBuilder(); List<Map<String,Object>> sources=new ArrayList<>();
  for(int i=0;i<hits.size();i++){Document d=hits.get(i);int n=i+1;Object page=d.getMetadata().get("page_number"),file=d.getMetadata().get("filename");context.append("[").append(n).append("] (").append(file).append(", page ").append(page).append(")\n").append(d.getText()).append("\n\n");Map<String,Object>x=new LinkedHashMap<>();x.put("index",n);x.put("docId",d.getMetadata().get("docId"));x.put("filename",file);x.put("page",page);x.put("snippet",d.getText());sources.add(x);}
  String cid=req.conversationId()==null?UUID.randomUUID().toString():req.conversationId();
  Flux<ServerSentEvent<String>> tokens=chatClient.prompt().system(s->s.text(SYSTEM).param("context",context.toString())).user(req.question()).advisors(a->a.param(ChatMemory.CONVERSATION_ID,cid)).stream().content().map(t->event("token",Map.of("t",t)));
  return Flux.concat(Flux.just(event("sources",sources)),tokens,Flux.just(event("done",Map.of()))).onErrorResume(e->Flux.just(event("error",Map.of("message",String.valueOf(e.getMessage())))));
 }
 private boolean isSummary(String q){String x=q.toLowerCase(Locale.ROOT);return x.matches(".*\\b(tell me something|tell me about|what is this|what's this|what does this|describe|overview|summari[sz]e|summary|main idea|about this|explain this (file|document|pdf))\\b.*") || x.matches(".*\\b(document|pdf|file)\\b.*") && x.matches(".*\\b(about|contains|content|overview|explain)\\b.*");}
 private ServerSentEvent<String> event(String name,Object payload){try{return ServerSentEvent.<String>builder().event(name).data(json.writeValueAsString(payload)).build();}catch(JsonProcessingException e){throw new IllegalStateException(e);}}
}

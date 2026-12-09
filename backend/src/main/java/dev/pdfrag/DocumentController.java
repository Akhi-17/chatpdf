package dev.pdfrag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException; import java.util.Map;
@RestController @RequestMapping("/api/documents")
public class DocumentController {
 private final IngestionService ingestion; public DocumentController(IngestionService ingestion){this.ingestion=ingestion;}
 @GetMapping public Object list(@AuthenticationPrincipal Jwt jwt){return ingestion.list(jwt.getSubject());}
 @PostMapping(consumes="multipart/form-data") public ResponseEntity<?> upload(@RequestParam("file") MultipartFile file,@AuthenticationPrincipal Jwt jwt)throws IOException{
  String name=file.getOriginalFilename(); if(file.isEmpty()||name==null||!name.toLowerCase().endsWith(".pdf")) return ResponseEntity.badRequest().body(Map.of("error","Upload a non-empty PDF file."));
  return ResponseEntity.status(HttpStatus.CREATED).body(ingestion.ingest(file,jwt.getSubject()));
 }
 @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable String id,@AuthenticationPrincipal Jwt jwt){ingestion.delete(id,jwt.getSubject());return ResponseEntity.noContent().build();}
}

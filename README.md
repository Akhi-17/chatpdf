# Folio — Chat with PDF (RAG)

A private AI document workspace built with Java 21, Spring Boot 3.4.5, Spring AI 1.0.0, Ollama, PostgreSQL/pgvector, and React/Vite.

## Requirements
- Java 21 and Maven 3.9+
- Node.js 18+
- Docker Desktop with WSL 2
- Ollama

## 1. Start PostgreSQL + pgvector
From the project root:

```powershell
docker compose up -d
docker compose ps
```

The container exposes PostgreSQL at `localhost:5433` (container port 5432). The database is `rag`, username `rag`, password `rag`.

Enable pgvector once:

```powershell
docker compose exec db psql -U rag -d rag
```

```sql
CREATE EXTENSION IF NOT EXISTS vector;
\q
```

## 2. Start Ollama

```powershell
ollama pull llama3.2
ollama pull nomic-embed-text
ollama list
```

Keep the Ollama service running at `http://localhost:11434`.

## 3. Start backend

```powershell
cd backend
mvn spring-boot:run
```

Backend: `http://localhost:8080`.

Defaults are configured in `backend/src/main/resources/application.yml`. For deployment, set a strong random `JWT_SECRET` of at least 32 bytes and configure `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, and `OLLAMA_BASE_URL` as environment variables. The default JWT secret is for local development only.

## 4. Start frontend

In a second terminal:

```powershell
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`.

## Authentication and privacy
- Register with a name, email, and password of at least 8 characters.
- Passwords are stored as BCrypt hashes.
- The API issues an HS256 JWT valid for 24 hours; the React app sends it as a Bearer token.
- Document list, upload, deletion, and vector retrieval are scoped to the authenticated user.
- Existing documents created before this authentication upgrade have no owner association. Sign in, then upload those PDFs again; the old unowned rows are intentionally not exposed to new accounts.

## Document understanding
The chat service detects broad overview/summary prompts (for example, “tell me about this document”, “what is this file about”, and “summarize the key points”), expands the retrieval query, retrieves a larger set of passages, and instructs the local chat model to provide a structured overview with passage citations. Specific questions retain focused retrieval.

## RAG flow
1. Upload PDF: page-aware text extraction, chunking, Ollama embeddings, and pgvector storage.
2. Ask: retrieve relevant chunks, scoped to the signed-in user and selected documents.
3. Answer: llama3.2 streams an answer with source filename/page citations.

Scanned/image-only PDFs are not OCR'd in this version; upload a text-selectable PDF. For production, add OCR, rate limits, refresh-token/revocation strategy, secure cookie/token storage, file scanning, and persistent conversation history.

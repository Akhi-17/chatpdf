# Folio — Chat with PDF

An AI-powered document workspace that lets users upload PDFs, ask natural-language questions, generate summaries and receive streamed answers with source citations using Retrieval-Augmented Generation (RAG).

**[Live demo](https://chatpdf-silk.vercel.app/)** · **[GitHub repository](https://github.com/Akhi-17/chatpdf)**

## Features

- Account registration and login with JWT authentication and BCrypt password hashing.
- PDF upload, document management and page-aware text extraction.
- OCR fallback for scanned PDFs using Tesseract.
- Semantic search using Gemini embeddings and PostgreSQL with pgvector.
- Document summaries, focused questions and conversational follow-ups.
- Streaming AI responses via Server-Sent Events (SSE), with filename and page citations when available.
- User-scoped document retrieval and conversation memory.
- Bounded retrieval context and question length to mitigate oversized AI requests.

## Technology stack

| Layer | Technology |
| --- | --- |
| Frontend | React, Vite |
| Backend | Java 21, Spring Boot 3.4.5, Spring AI 1.0.0 |
| Authentication | Spring Security, JWT, BCrypt |
| Language model | Groq — `openai/gpt-oss-20b` |
| Embeddings | Gemini — `gemini-embedding-001` (768 dimensions) |
| Database | PostgreSQL, pgvector, Supabase |
| PDF and OCR | Apache PDFBox, Tesseract |
| Build and deployment | Maven, Docker, Render, Vercel |

## Architecture

```mermaid
flowchart TD
    U[User] --> F[React / Vercel]
    F <-->|REST, JWT, SSE| B[Spring Boot / Render]
    B --> P[PDF extraction and OCR]
    P --> C[Text chunking]
    C --> E[Gemini embeddings]
    E --> V[(Supabase PostgreSQL / pgvector)]
    B --> Q[Question embedding]
    Q --> E
    Q --> R[User-scoped similarity search]
    V --> R
    R --> T[Context budgeting]
    T --> G[Groq LLM]
    G -->|Streamed answer| B
```

## How RAG works

1. **Ingestion:** Extract text from uploaded PDF pages, use OCR when text extraction yields no readable content, and split the text into chunks.
2. **Embedding:** Convert chunks into 768-dimensional vectors and store them with document and owner metadata in pgvector.
3. **Retrieval:** Embed the question and search for relevant passages belonging to the authenticated user and selected documents.
4. **Context preparation:** Build numbered source passages within a bounded character budget. Overview requests use broader retrieval than focused questions.
5. **Generation:** Send the question, retrieved context and recent conversation history to Groq. Stream the answer and source information to the frontend.

## Project structure

```text
chatpdf/
├── backend/
│   ├── src/main/java/dev/pdfrag/
│   │   ├── AuthController.java
│   │   ├── SecurityConfig.java
│   │   ├── DocumentController.java
│   │   ├── IngestionService.java
│   │   ├── OcrService.java
│   │   ├── ChatController.java
│   │   ├── ChatService.java
│   │   └── AppConfig.java
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   └── schema.sql
│   ├── Dockerfile
│   ├── settings.xml
│   └── pom.xml
├── frontend/
│   ├── src/
│   ├── package.json
│   └── vite.config.js
├── docker-compose.yml
└── README.md
```

## Run locally

### Prerequisites

- Java 21 or compatible newer JDK, Maven 3.9+
- Node.js 22 LTS and npm
- Docker with Docker Compose (or a configured PostgreSQL database with pgvector)
- Groq and Gemini API keys
- Tesseract OCR for scanned PDF support

### 1. Clone the repository

```powershell
git clone https://github.com/Akhi-17/chatpdf.git
cd chatpdf
```

### 2. Start PostgreSQL and pgvector

```powershell
docker compose up -d
docker compose ps
docker compose exec db psql -U rag -d rag -c "CREATE EXTENSION IF NOT EXISTS vector;"
```

The local Compose database uses port `5433`. Alternatively, configure a Supabase PostgreSQL connection with pgvector enabled.

### 3. Configure and start the backend

In PowerShell, set environment variables for the current terminal session:

```powershell
$env:DB_URL = 'jdbc:postgresql://localhost:5433/rag'
$env:DB_USERNAME = 'rag'
$env:DB_PASSWORD = 'rag'
$env:GROQ_API_KEY = '<your-groq-api-key>'
$env:GEMINI_API_KEY = '<your-gemini-api-key>'
$env:JWT_SECRET = '<your-strong-random-secret-at-least-32-bytes>'
$env:APP_CORS_ORIGIN = 'http://localhost:5173'
$env:TESSERACT_EXECUTABLE = 'C:/Program Files/Tesseract-OCR/tesseract.exe'
$env:TESSERACT_DATA_PATH = 'C:/Program Files/Tesseract-OCR/tessdata'
cd backend
mvn spring-boot:run
```

Replace placeholders and adjust OCR paths for your installation. The database credentials shown are local development defaults only. Do not commit real secrets. Backend: `http://localhost:8080`.

### 4. Start the frontend

Open another terminal in the repository root:

```powershell
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. The Vite development proxy forwards `/api` requests to the local backend. Remove any production `VITE_API_URL` override when using the local proxy.

## API endpoints

| Method | Endpoint | Description |
| --- | --- | --- |
| POST | `/api/auth/register` | Register an account |
| POST | `/api/auth/login` | Authenticate and obtain a JWT |
| GET | `/api/documents` | List the user's documents |
| POST | `/api/documents` | Upload a PDF (`multipart/form-data`, field `file`) |
| DELETE | `/api/documents/{id}` | Delete an owned document |
| POST | `/api/chat` | Stream a document-grounded answer |

Protected endpoints require `Authorization: Bearer <token>`. Chat responses use SSE events for sources, tokens, completion and errors.

## Cloud deployment

| Service | Configuration |
| --- | --- |
| Render | Docker web service, root directory `backend` |
| Vercel | Vite project, root directory `frontend`, build `npm run build`, output `dist` |
| Supabase | PostgreSQL with pgvector enabled; session pooler connection |

Backend URL: https://chatpdf-backend-9vb7.onrender.com

Set backend environment variables in Render: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `GROQ_API_KEY`, `GEMINI_API_KEY`, `JWT_SECRET`, `APP_CORS_ORIGIN`, `PORT`, `TESSERACT_EXECUTABLE` and `TESSERACT_DATA_PATH`. The production CORS origin is `https://chatpdf-silk.vercel.app` (no trailing slash).

Set `VITE_API_URL=https://chatpdf-backend-9vb7.onrender.com/api` in Vercel and rebuild after changing it. Keep credentials on the backend only.

## Engineering highlights

- **Retrieval isolation:** Owner and selected-document metadata filters restrict vector search.
- **Context budgeting:** Up to 10,000 context characters, 2,000 characters per passage and 2,000 characters per question; retrieval uses four chunks for focused questions and six for summaries, with a four-message memory window.
- **Streaming:** SSE delivers source information and incremental answer tokens without waiting for the entire response.
- **Cloud migration:** Replaced local Ollama inference with Groq generation and Gemini embeddings. Existing embeddings from a different model must be re-indexed rather than mixed with the new embedding space.

## Production validation

The following manual tests passed after deployment:

- [x] Login
- [x] PDF upload
- [x] Document overview
- [x] Document summarization
- [x] Follow-up questions
- [x] Source citations
- [x] No HTTP 413 error during the tested requests

## Limitations and future improvements

- Free-tier hosting may introduce cold starts; AI providers impose usage limits.
- OCR quality varies with scan quality and handwriting; production OCR testing remains pending.
- Retrieval-based summaries may not cover every page of a large document.
- Character limits are not an exact full-request token budget; oversized requests may still occur.
- Retrieved document text and questions are sent to external AI providers. Avoid uploading confidential material without appropriate authorization.
- Planned improvements: rate limiting, upload security checks, token revocation, persistent conversation history, full-request token budgeting, automated tests, load testing and a security audit.

## Author

**Akhilesh Yadav** — [GitHub @Akhi-17](https://github.com/Akhi-17)

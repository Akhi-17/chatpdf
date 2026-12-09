
import { useEffect, useRef, useState } from "react";

import {
 authenticate,
 clearSession,
 deleteDocument,
 getUser,
 listDocuments,
 setSession,
 streamChat,
 uploadDocument
} from "./api.js";

const generateId = () => crypto.randomUUID();

const suggestions = [
 {
  icon: "✧",
  title: "Give me an overview",
  sub: "What is this document about?",
  question: "Tell me about this document."
 },
 {
  icon: "☷",
  title: "Summarize the key points",
  sub: "Find the most important ideas.",
  question: "Summarize the main points and key takeaways."
 },
 {
  icon: "⌕",
  title: "Find specific information",
  sub: "Search for a topic or detail.",
  question: "What are the most important concepts discussed?"
 }
];

export default function App() {

 const [user, setUser] = useState(getUser);
 const [authMode, setAuthMode] = useState("login");

 const [authForm, setAuthForm] = useState({
  name: "",
  email: "",
  password: ""
 });

 const [authBusy, setAuthBusy] = useState(false);
 const [authError, setAuthError] = useState("");

 const [documents, setDocuments] = useState([]);
 const [selectedDocuments, setSelectedDocuments] = useState(new Set());

 const [messages, setMessages] = useState([]);
 const [input, setInput] = useState("");

 const [busy, setBusy] = useState(false);
 const [uploading, setUploading] = useState(false);
 const [notice, setNotice] = useState("");

 const [conversationId, setConversationId] = useState(generateId);

 const endRef = useRef(null);
 const fileRef = useRef(null);
 const sessionRef = useRef(0);

 function resetWorkspace() {
  sessionRef.current++;

  setUser(null);
  setDocuments([]);
  setSelectedDocuments(new Set());
  setMessages([]);
  setInput("");
  setNotice("");
  setBusy(false);
  setUploading(false);
  setConversationId(generateId());
 }

 useEffect(() => {
  function handleSessionExpired() {
   clearSession();
   resetWorkspace();
  }

  window.addEventListener(
      "auth-expired",
      handleSessionExpired
  );

  return () => {
   window.removeEventListener(
       "auth-expired",
       handleSessionExpired
   );
  };
 }, []);

 useEffect(() => {
  if (!user) return;

  let active = true;

  async function loadDocuments() {
   try {
    const data = await listDocuments();

    if (active) {
     setDocuments(data);
    }
   } catch (error) {
    if (active) {
     setNotice(error.message);
    }
   }
  }

  loadDocuments();

  return () => {
   active = false;
  };
 }, [user]);

 useEffect(() => {
  endRef.current?.scrollIntoView({
   behavior: "smooth",
   block: "end"
  });
 }, [messages]);

 async function submitAuth(event) {
  event.preventDefault();

  setAuthBusy(true);
  setAuthError("");

  try {
   const data = await authenticate(authMode, authForm);

   setSession(data);
   setUser(data.user);

   setAuthForm({
    name: "",
    email: "",
    password: ""
   });

  } catch (error) {
   setAuthError(error.message);
  } finally {
   setAuthBusy(false);
  }
 }

 function logout() {
  clearSession();
  resetWorkspace();
  setAuthMode("login");
  setAuthError("");
 }

 function changeAuthMode(mode) {
  setAuthMode(mode);
  setAuthError("");
 }

 async function handleUpload(event) {
  const files = Array.from(event.target.files);
  event.target.value = "";

  if (!files.length || uploading) return;

  const currentSession = sessionRef.current;

  setUploading(true);
  setNotice("");

  try {
   for (const file of files) {
    if (sessionRef.current !== currentSession) return;

    const document = await uploadDocument(file);

    if (sessionRef.current !== currentSession) return;

    setDocuments(previous => [
     document,
     ...previous
    ]);

    setSelectedDocuments(previous => {
     const updated = new Set(previous);
     updated.add(document.id);
     return updated;
    });
   }

  } catch (error) {
   if (sessionRef.current === currentSession) {
    setNotice(error.message);
   }
  } finally {
   if (sessionRef.current === currentSession) {
    setUploading(false);
   }
  }
 }

 async function handleDelete(id) {
  const currentSession = sessionRef.current;

  try {
   await deleteDocument(id);

   if (sessionRef.current !== currentSession) return;

   setDocuments(previous =>
       previous.filter(document => document.id !== id)
   );

   setSelectedDocuments(previous => {
    const updated = new Set(previous);
    updated.delete(id);
    return updated;
   });

  } catch (error) {
   if (sessionRef.current === currentSession) {
    setNotice(error.message);
   }
  }
 }

 function toggleDocument(id) {
  setSelectedDocuments(previous => {
   const updated = new Set(previous);

   if (updated.has(id)) {
    updated.delete(id);
   } else {
    updated.add(id);
   }

   return updated;
  });
 }

 function newChat() {
  if (busy) return;

  setMessages([]);
  setInput("");
  setNotice("");
  setConversationId(generateId());
 }

 async function sendMessage(event, prompt) {
  event?.preventDefault();

  const question = (prompt ?? input).trim();

  if (!question || busy || !documents.length) return;

  const currentSession = sessionRef.current;
  const assistantId = generateId();

  setInput("");
  setBusy(true);
  setNotice("");

  setMessages(previous => [
   ...previous,
   {
    id: generateId(),
    role: "user",
    text: question
   },
   {
    id: assistantId,
    role: "assistant",
    text: "",
    sources: [],
    streaming: true
   }
  ]);

  function updateMessage(update) {
   if (sessionRef.current !== currentSession) return;

   setMessages(previous =>
       previous.map(message =>
           message.id === assistantId
               ? update(message)
               : message
       )
   );
  }

  try {
   await streamChat(
       {
        question,
        documentIds: [...selectedDocuments],
        conversationId
       },
       {
        onSources: sources => {
         updateMessage(message => ({
          ...message,
          sources
         }));
        },

        onToken: token => {
         updateMessage(message => ({
          ...message,
          text: message.text + token
         }));
        },

        onError: error => {
         updateMessage(message => ({
          ...message,
          error
         }));
        },

        onDone: () => {
         updateMessage(message => ({
          ...message,
          streaming: false
         }));
        }
       }
   );

  } catch (error) {
   updateMessage(message => ({
    ...message,
    error: error.message || "Connection lost. Try again."
   }));

  } finally {
   updateMessage(message => ({
    ...message,
    streaming: false
   }));

   if (sessionRef.current === currentSession) {
    setBusy(false);
   }
  }
 }

 if (!user) {
  return (
      <AuthScreen
          mode={authMode}
          setMode={changeAuthMode}
          form={authForm}
          setForm={setAuthForm}
          onSubmit={submitAuth}
          busy={authBusy}
          error={authError}
      />
  );
 }

 const scope = selectedDocuments.size
     ? `${selectedDocuments.size} selected`
     : "All your documents";

 return (
     <div className="shell">

      <aside className="sidebar">

       <div className="brand">
        <div className="brand-mark">✦</div>

        <div>
         <b>folio</b>
         <small>AI document workspace</small>
        </div>
       </div>

       <button
           className="primary upload-btn"
           onClick={() => fileRef.current?.click()}
           disabled={uploading}
       >
        <span>＋</span>

        {uploading
            ? "Indexing documents…"
            : "Upload PDF"}
       </button>

       <input
           ref={fileRef}
           hidden
           type="file"
           accept="application/pdf"
           multiple
           onChange={handleUpload}
       />

       <div className="side-heading">
        <span>YOUR LIBRARY</span>
        <span className="count">
                        {documents.length}
                    </span>
       </div>

       <div className="documents">

        {documents.length === 0 ? (

            <div className="empty-library">
             <div className="empty-icon">▤</div>

             <b>No documents yet</b>

             <p>
              Upload a PDF to start building
              your library.
             </p>
            </div>

        ) : (

            documents.map(document => (

                <div
                    className={`document-row ${
                        selectedDocuments.has(document.id)
                            ? "active"
                            : ""
                    }`}
                    key={document.id}
                >

                 <button
                     className="doc-select"
                     onClick={() =>
                         toggleDocument(document.id)
                     }
                 >
                                    <span className="pdf-icon">
                                        PDF
                                    </span>

                  <span className="doc-info">

                                        <b title={document.filename}>
                                            {document.filename}
                                        </b>

                                        <small>
                                            {document.pages} pages ·{" "}
                                         {document.chunks} sections
                                        </small>

                                    </span>
                 </button>

                 <button
                     className="delete-doc"
                     title="Delete document"
                     aria-label={`Delete ${document.filename}`}
                     disabled={busy}
                     onClick={() =>
                         handleDelete(document.id)
                     }
                 >
                  ×
                 </button>

                </div>
            ))
        )}

       </div>

       <div className="sidebar-bottom">

        <div className="plan-card">
         <div className="plan-icon">✧</div>

         <b>Your private workspace</b>

         <p>
          Your documents are associated
          with your account.
         </p>
        </div>

        <div className="profile">

         <div className="avatar">
          {user.name?.[0]?.toUpperCase() || "U"}
         </div>

         <div className="profile-info">
          <b>{user.name}</b>
          <small>{user.email}</small>
         </div>

         <button
             className="logout"
             onClick={logout}
             title="Sign out"
             aria-label="Sign out"
         >
          ↗
         </button>

        </div>

       </div>

      </aside>

      <main className="workspace">

       <header className="topbar">

        <div>
         <span className="crumb">Workspace</span>
         <span className="slash">/</span>
         <b>Document chat</b>
        </div>

        <div className="top-actions">

                        <span className="secure">
                            <i /> Private session
                        </span>

         <button
             className="new-chat"
             onClick={newChat}
             disabled={busy}
         >
          ＋ New chat
         </button>

        </div>

       </header>

       <section className="chat-area">

        <div className="thread">

         {messages.length === 0 ? (

             <div className="welcome">

              <div className="welcome-kicker">
               <span />
               YOUR AI READING COMPANION
              </div>

              <h1>
               Understand your documents.
               <br />
               <em>Think a little bigger.</em>
              </h1>

              <p>
               Ask questions, uncover key ideas,
               and get clear answers grounded
               in the files you upload.
              </p>

              <div className="suggestion-grid">

               {suggestions.map(suggestion => (

                   <button
                       className="suggestion"
                       key={suggestion.title}
                       onClick={() =>
                           sendMessage(
                               null,
                               suggestion.question
                           )
                       }
                       disabled={
                           !documents.length || busy
                       }
                   >

                                            <span className="suggestion-icon">
                                                {suggestion.icon}
                                            </span>

                    <b>{suggestion.title}</b>

                    <small>{suggestion.sub}</small>

                   </button>

               ))}

              </div>

              {!documents.length && (
                  <div className="upload-hint">
                   Start by uploading a PDF
                   from your library <span>←</span>
                  </div>
              )}

             </div>

         ) : (

             <>
              {messages.map(message => (
                  <Message
                      key={message.id}
                      message={message}
                  />
              ))}

              <div ref={endRef} />
             </>

         )}

        </div>

       </section>

       {notice && (

           <div className="notice">

            {notice}

            <button
                onClick={() => setNotice("")}
                aria-label="Dismiss notice"
            >
             ×
            </button>

           </div>

       )}

       <div className="composer-wrap">

        <div className="scope-line">
         <span className="scope-dot" />

         {scope}

         <span>·</span>

         Answers grounded in your sources
        </div>

        <form
            className="composer"
            onSubmit={sendMessage}
        >

                        <textarea
                            rows={1}
                            value={input}
                            placeholder={
                             documents.length
                                 ? "Ask anything about your documents…"
                                 : "Upload a PDF to start a conversation"
                            }
                            onChange={event =>
                                setInput(event.target.value)
                            }
                            onKeyDown={event => {
                             if (
                                 event.key === "Enter" &&
                                 !event.shiftKey &&
                                 !event.nativeEvent.isComposing
                             ) {
                              event.preventDefault();
                              sendMessage(event);
                             }
                            }}
                        />

         <button
             type="submit"
             aria-label="Send message"
             disabled={
                 busy ||
                 !input.trim() ||
                 !documents.length
             }
         >
          {busy
              ? <span className="spinner" />
              : "↑"}
         </button>

        </form>

        <div className="composer-foot">
         Press <kbd>Enter</kbd> to send ·{" "}
         <kbd>Shift + Enter</kbd> for a new line
        </div>

       </div>

      </main>

     </div>
 );
}


function AuthScreen({
                     mode,
                     setMode,
                     form,
                     setForm,
                     onSubmit,
                     busy,
                     error
                    }) {

 const isLogin = mode === "login";

 function handleChange(event) {
  const { name, value } = event.target;

  setForm(previous => ({
   ...previous,
   [name]: value
  }));
 }

 return (
     <div className="auth-page">

      <div className="auth-art">

       <div className="brand auth-brand">

        <div className="brand-mark">✦</div>

        <div>
         <b>folio</b>
         <small>AI document workspace</small>
        </div>

       </div>

       <div className="art-copy">

                    <span className="welcome-kicker">
                        <span />
                        YOUR IDEAS, IN CONTEXT
                    </span>

        <h1>
         Make every
         <br />
         document <em>make sense.</em>
        </h1>

        <p>
         Your personal AI workspace for reading
         deeply, finding answers, and turning
         information into insight.
        </p>

        <div className="floating-paper paper-one">

         <span>PDF · 12 pages</span>
         <b>Research overview</b>
         <i>Key findings and insights…</i>

        </div>

        <div className="floating-paper paper-two">

         <span>✦ AI INSIGHT</span>
         <b>Here’s the big idea</b>
         <i>
          Three themes emerge from your document.
         </i>

        </div>

       </div>

       <div className="art-footer">
        Private by design · Powered by your documents
       </div>

      </div>

      <div className="auth-panel">

       <form
           className="auth-form"
           onSubmit={onSubmit}
       >

        <div className="mobile-brand">
         ✦ folio
        </div>

        <span className="form-eyebrow">
                        {isLogin
                            ? "WELCOME BACK"
                            : "GET STARTED"}
                    </span>

        <h2>
         {isLogin
             ? "Sign in to Folio"
             : "Create your workspace"}
        </h2>

        <p className="form-sub">
         {isLogin
             ? "Pick up where your reading left off."
             : "A clearer way to work with your documents."}
        </p>

        {!isLogin && (

            <label>
             Your name

             <input
                 required
                 name="name"
                 autoComplete="name"
                 value={form.name}
                 onChange={handleChange}
                 placeholder="Alex Morgan"
             />
            </label>

        )}

        <label>
         Email address

         <input
             required
             name="email"
             type="email"
             autoComplete="email"
             value={form.email}
             onChange={handleChange}
             placeholder="you@example.com"
         />
        </label>

        <label>
         Password

         <input
             required
             name="password"
             type="password"
             minLength={isLogin ? undefined : 8}
             autoComplete={
              isLogin
                  ? "current-password"
                  : "new-password"
             }
             value={form.password}
             onChange={handleChange}
             placeholder={
              isLogin
                  ? "Enter your password"
                  : "At least 8 characters"
             }
         />
        </label>

        {error && (
            <div className="auth-error">
             {error}
            </div>
        )}

        <button
            type="submit"
            className="primary auth-submit"
            disabled={busy}
        >
         {busy
             ? "Please wait…"
             : isLogin
                 ? "Sign in →"
                 : "Create account →"}
        </button>

        <div className="switch-auth">

         {isLogin
             ? "New to Folio?"
             : "Already have an account?"}

         {" "}

         <button
             type="button"
             disabled={busy}
             onClick={() =>
                 setMode(
                     isLogin ? "register" : "login"
                 )
             }
         >
          {isLogin
              ? "Create an account"
              : "Sign in"}
         </button>

        </div>

        <div className="auth-privacy">
         🔒 Your documents stay private to your account.
        </div>

       </form>

      </div>

     </div>
 );
}


function Message({ message }) {

 const [openSource, setOpenSource] = useState(null);

 function toggleSource(index) {
  setOpenSource(previous =>
      previous === index ? null : index
  );
 }

 if (message.role === "user") {
  return (
      <div className="user-message">
       <div>{message.text}</div>
      </div>
  );
 }

 const parts = message.text.split(/(\[\d+\])/g);

 return (
     <article className="assistant-message">

      <div className="assistant-avatar">
       ✦
      </div>

      <div className="assistant-content">

       <div className="assistant-label">
        Folio <span>· AI assistant</span>
       </div>

       <div className="answer">

        {parts.map((part, index) => {

         const match = part.match(/^\[(\d+)\]$/);

         if (!match) return part;

         const sourceIndex = Number(match[1]);

         return (
             <button
                 key={index}
                 className="cite"
                 onClick={() =>
                     toggleSource(sourceIndex)
                 }
             >
              {sourceIndex}
             </button>
         );
        })}

        {message.streaming && (
            <span className="caret" />
        )}

       </div>

       {message.error && (
           <p className="auth-error">
            {message.error}
           </p>
       )}

       {message.sources?.length > 0 &&
           !message.streaming && (

               <div className="source-panel">

                <b>
                 Sources · {message.sources.length}
                </b>

                {message.sources.map(source => (

                    <div
                        className="source-item"
                        key={source.index}
                    >

                     <button
                         onClick={() =>
                             toggleSource(source.index)
                         }
                     >

                      <span>[{source.index}]</span>

                      <b>{source.filename}</b>

                      <small>
                       Page {source.page}
                      </small>

                      <i>
                       {openSource === source.index
                           ? "−"
                           : "＋"}
                      </i>

                     </button>

                     {openSource === source.index && (
                         <blockquote>
                          {source.snippet}
                         </blockquote>
                     )}

                    </div>

                ))}

               </div>

           )}

      </div>

     </article>
 );
}

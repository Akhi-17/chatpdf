
const API = import.meta.env.VITE_API_URL || "/api";

export function getToken() {
    return localStorage.getItem("pdf-rag-token");
}

export function setSession(data) {
    localStorage.setItem("pdf-rag-token", data.token);
    localStorage.setItem("pdf-rag-user", JSON.stringify(data.user));
}

export function clearSession() {
    localStorage.removeItem("pdf-rag-token");
    localStorage.removeItem("pdf-rag-user");
}

export function getUser() {
    try {
        return JSON.parse(localStorage.getItem("pdf-rag-user") || "null");
    } catch {
        return null;
    }
}

async function request(path, options = {}) {
    const headers = new Headers(options.headers || {});
    const token = getToken();

    if (token) {
        headers.set("Authorization", `Bearer ${token}`);
    }

    const response = await fetch(`${API}${path}`, {
        ...options,
        headers
    });

    if (response.status === 401) {
        clearSession();
        window.dispatchEvent(new Event("auth-expired"));
    }

    if (!response.ok) {
        let message = "Request failed.";

        try {
            const body = await response.json();
            message = body.detail || body.error || body.message || message;
        } catch {
            // Use the default error message.
        }

        throw new Error(message);
    }

    return response;
}

export async function authenticate(mode, payload) {
    const response = await fetch(`${API}/auth/${mode}`, {
        method: "POST",
        headers: {
            "Content-Type": "application/json"
        },
        body: JSON.stringify(payload)
    });

    if (!response.ok) {
        let message = "Authentication failed.";

        try {
            const body = await response.json();
            message = body.detail || body.message || message;
        } catch {
            // Use the default error message.
        }

        throw new Error(message);
    }

    return response.json();
}

export async function listDocuments() {
    const response = await request("/documents");
    return response.json();
}

export async function uploadDocument(file) {
    const formData = new FormData();
    formData.append("file", file);

    const response = await request("/documents", {
        method: "POST",
        body: formData
    });

    return response.json();
}

export async function deleteDocument(id) {
    await request(`/documents/${id}`, {
        method: "DELETE"
    });
}

export async function streamChat(
    { question, documentIds, conversationId },
    handlers
) {
    const response = await request("/chat", {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            Accept: "text/event-stream"
        },
        body: JSON.stringify({
            question,
            documentIds,
            conversationId
        })
    });

    if (!response.body) {
        throw new Error("Streaming response is unavailable.");
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();

    let buffer = "";

    function consumeEvent(raw) {
        let event = "message";
        const data = [];

        for (const line of raw.split(/\r?\n/)) {
            if (line.startsWith("event:")) {
                event = line.slice(6).trim();
            } else if (line.startsWith("data:")) {
                data.push(line.slice(5).trim());
            }
        }

        if (!data.length) {
            return;
        }

        const payload = JSON.parse(data.join("\n"));

        switch (event) {
            case "sources":
                handlers.onSources?.(payload);
                break;

            case "token":
                handlers.onToken?.(payload.t);
                break;

            case "error":
                handlers.onError?.(payload.message);
                break;

            case "done":
                handlers.onDone?.();
                break;

            default:
                break;
        }
    }

    try {
        while (true) {
            const { value, done } = await reader.read();

            if (done) {
                break;
            }

            buffer += decoder.decode(value, { stream: true });

            let match;

            while ((match = /\r?\n\r?\n/.exec(buffer))) {
                consumeEvent(buffer.slice(0, match.index));

                buffer = buffer.slice(
                    match.index + match[0].length
                );
            }
        }

        buffer += decoder.decode();

        if (buffer.trim()) {
            consumeEvent(buffer);
        }
    } finally {
        reader.releaseLock();
    }
}

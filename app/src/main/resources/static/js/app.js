// Progressive enhancement only: every page works server-rendered without this file.

let editor = null;

function initEditor() {
    const textarea = document.getElementById("answer");
    if (!textarea || editor || typeof EasyMDE === "undefined") return;

    editor = new EasyMDE({
        element: textarea,
        forceSync: true, // keep <textarea> in sync so the HTMX form posts the latest text
        spellChecker: false,
        autoDownloadFontAwesome: false, // icons are self-hosted in /vendor/font-awesome
        autosave: { enabled: true, uniqueId: "answer:" + location.pathname, delay: 2000 },
        placeholder: textarea.getAttribute("placeholder"),
        toolbar: ["heading", "bold", "italic", "|", "unordered-list", "ordered-list", "code", "table",
                  "|", "preview", "side-by-side", "fullscreen"],
        status: false,
        minHeight: "400px",
    });

    const counter = document.getElementById("charcount");
    if (counter) {
        const min = Number(counter.dataset.min || 0);
        const update = () => {
            const n = editor.value().trim().length;
            counter.textContent = n.toLocaleString();
            counter.classList.toggle("ok", n >= min);
        };
        editor.codemirror.on("change", update);
        update();
    }
}

// ```mermaid fences render server-side as <pre><code class="language-mermaid">.
// Swap them for <div class="mermaid"> and let Mermaid draw them.
async function renderMermaid(root) {
    if (typeof mermaid === "undefined") return;
    const blocks = root.querySelectorAll("pre > code.language-mermaid");
    if (blocks.length === 0) return;

    const nodes = [];
    blocks.forEach((code) => {
        const div = document.createElement("div");
        div.className = "mermaid";
        div.textContent = code.textContent;
        code.parentElement.replaceWith(div);
        nodes.push(div);
    });
    try {
        await mermaid.run({ nodes });
    } catch (e) {
        console.warn("Mermaid render failed", e);
    }
}

document.addEventListener("DOMContentLoaded", () => {
    if (typeof mermaid !== "undefined") {
        // strict: diagrams can't run scripts or click handlers from user text
        const dark = window.matchMedia("(prefers-color-scheme: dark)").matches;
        mermaid.initialize({ startOnLoad: false, securityLevel: "strict", theme: dark ? "dark" : "neutral" });
    }
    initEditor();
    renderMermaid(document);
});

// CSRF: every htmx request carries the session's token (plain forms send it as a hidden _csrf field).
document.addEventListener("htmx:configRequest", (evt) => {
    const meta = document.querySelector('meta[name="csrf-token"]');
    if (meta) evt.detail.headers["X-CSRF-Token"] = meta.content;
});

// Slow admin actions (dry run, AI generation) are plain form posts that take up to a minute:
// disable the button and say so, so nobody clicks twice and spends quota twice.
document.addEventListener("submit", (evt) => {
    const form = evt.target;
    if (!form.matches?.("form[data-slow]")) return;
    const button = evt.submitter || form.querySelector("button[type=submit]");
    if (button) {
        button.disabled = true;
        button.textContent = form.dataset.slow;
    }
});

document.addEventListener("htmx:afterSettle", (evt) => renderMermaid(evt.target));

// Clear the saved draft once an attempt has been accepted.
document.addEventListener("htmx:afterRequest", (evt) => {
    const form = evt.detail.elt;
    const accepted = evt.detail.xhr?.getResponseHeader("HX-Push-Url"); // absent on validation errors
    if (form?.matches?.("form[hx-post]") && accepted && editor) {
        editor.clearAutosavedValue();
    }
});

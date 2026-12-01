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
// A diagram that doesn't parse or draw is shown as its source in a code block with a short note,
// instead of Mermaid's red "Syntax error in text" graphic. Diagrams inside a closed <details>
// wait until it is opened (Mermaid can't measure hidden elements).
function showMermaidSource(el, source) {
    const box = document.createElement("div");
    box.className = "mermaid-fallback";
    const note = document.createElement("p");
    note.className = "small muted";
    note.textContent = "This diagram couldn't be drawn, so its source is shown instead.";
    const pre = document.createElement("pre");
    const code = document.createElement("code");
    code.textContent = source;
    pre.appendChild(code);
    box.append(note, pre);
    el.replaceWith(box);
}

async function renderMermaid(root) {
    if (typeof mermaid === "undefined") return;
    const blocks = [...root.querySelectorAll("pre > code.language-mermaid")]
        .filter((code) => !code.closest("details:not([open])"));
    for (const code of blocks) {
        const source = code.textContent;
        const div = document.createElement("div");
        div.className = "mermaid";
        div.textContent = source;
        code.parentElement.replaceWith(div);
        try {
            await mermaid.parse(source); // throws on invalid syntax, before anything is drawn
            await mermaid.run({ nodes: [div] });
        } catch (e) {
            console.warn("Mermaid render failed", e);
            showMermaidSource(div, source);
        }
    }
}

document.addEventListener("toggle", (evt) => {
    if (evt.target.matches?.("details[open]")) renderMermaid(evt.target);
}, true);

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

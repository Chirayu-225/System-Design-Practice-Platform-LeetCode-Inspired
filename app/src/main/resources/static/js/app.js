// Progressive enhancement only: every page works server-rendered without this file.

let editor = null;
const PAGE = location.pathname; // htmx changes the address after a submission; the draft belongs to this page

// EasyMDE's preview keeps raw HTML from the text, scripts included. Be as strict as the server's renderer:
// only the tags Markdown makes stay, any other tag is shown as text, and links go to web or mail addresses.
const PREVIEW_TAGS = new Set(["a", "blockquote", "br", "code", "del", "em", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "img",
    "input", "li", "ol", "p", "pre", "strong", "table", "tbody", "td", "th", "thead", "tr", "ul"]);
const PREVIEW_ATTRIBUTES = new Set(["align", "alt", "checked", "disabled", "href", "src", "start", "title", "type"]);
const SAFE_URL = /^(https?:|mailto:|[/?#]|[^:]*$)/i;

function sanitizePreview(html) {
    const body = new DOMParser().parseFromString(html, "text/html").body; // an inert document: nothing in it runs or loads
    for (const el of [...body.querySelectorAll("*")]) {
        if (!PREVIEW_TAGS.has(el.localName) || (el.localName === "input" && el.type !== "checkbox")) {
            el.replaceWith(el.outerHTML); // a string argument becomes text
            continue;
        }
        for (const name of el.getAttributeNames()) {
            const unsafeUrl = (name === "href" || name === "src") && !SAFE_URL.test(el.getAttribute(name));
            if (!PREVIEW_ATTRIBUTES.has(name) || unsafeUrl) el.removeAttribute(name);
        }
    }
    return body.innerHTML;
}

function initEditor() {
    const textarea = document.getElementById("answer");
    if (!textarea || editor || typeof EasyMDE === "undefined") return;

    editor = new EasyMDE({
        element: textarea,
        forceSync: true, // keep <textarea> in sync so the HTMX form posts the latest text
        spellChecker: false,
        autoDownloadFontAwesome: false, // icons are self-hosted in /vendor/font-awesome
        autosave: { enabled: true, uniqueId: "answer:" + PAGE, delay: 2000 },
        placeholder: textarea.getAttribute("placeholder"),
        toolbar: ["heading", "bold", "italic", "|", "unordered-list", "ordered-list", "code", "table",
                  "|", "preview", "side-by-side", "fullscreen"],
        status: false,
        renderingConfig: { sanitizerFunction: sanitizePreview },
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

// EasyMDE forgets the saved draft on every submit of its form. Save it again at once (this listener runs
// after the editor's own): only an accepted attempt may remove it.
document.addEventListener("submit", (evt) => {
    if (editor && evt.target.matches?.("form[hx-post]")) editor.autosave();
});

document.addEventListener("htmx:afterRequest", (evt) => {
    const form = evt.detail.elt;
    const accepted = evt.detail.xhr?.getResponseHeader("HX-Push-Url"); // absent on validation errors
    if (form?.matches?.("form[hx-post]") && accepted && editor) {
        clearTimeout(editor._autosave_timeout); // a save still waiting from the last keystrokes
        editor.clearAutosavedValue();
    }
});

function draftIsSaved() {
    try {
        return localStorage.getItem("smde_answer:" + PAGE) === editor?.value();
    } catch (e) {
        return false; // storage is blocked
    }
}

// htmx shows nothing for an error status or a dead connection, so a refused submission looked like a dead
// button. Say what happened, and whether the text is safe.
function showSubmitFailure(evt) {
    const form = evt.detail.elt;
    if (!form?.matches?.("form[hx-post]")) return; // a background poll: it tries again by itself
    const status = evt.detail.xhr?.status;
    const saved = draftIsSaved();
    const box = document.createElement("div");
    box.className = "alert error";
    box.setAttribute("role", "alert");
    const what = document.createElement("strong");
    const next = document.createElement("p");
    if (status === 403) { // the CSRF check: the server restarted or the session timed out
        what.textContent = "Your session has ended, so your answer wasn't submitted.";
        const link = document.createElement("a");
        link.href = "/login?next=" + encodeURIComponent(PAGE);
        link.textContent = "Sign in again";
        next.append(link, saved ? ". Your text is saved as a draft in this browser and will be here when you come back."
                                : ". Copy your text first: this browser didn't save a draft.");
    } else {
        what.textContent = status ? "Something went wrong (error " + status + "). Your answer may not have been submitted."
                                  : "The site couldn't be reached. Check your connection.";
        next.append(saved ? "Your text is saved as a draft in this browser. Wait a minute, then submit again."
                          : "Wait a minute, then submit again. Copy your text before you leave this page.");
    }
    box.append(what, next);
    document.querySelector(form.getAttribute("hx-target")).replaceChildren(box);
}

document.addEventListener("htmx:responseError", showSubmitFailure);
document.addEventListener("htmx:sendError", showSubmitFailure);

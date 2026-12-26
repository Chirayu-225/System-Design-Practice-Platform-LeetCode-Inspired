// Checks static/js/app.js without a browser: node --test src/test/js/app.test.mjs (Node 20+, no packages).
// The page, EasyMDE and htmx are small stand-ins that behave like the real ones where it matters here.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import vm from "node:vm";

const APP_JS = readFileSync(new URL("../../main/resources/static/js/app.js", import.meta.url), "utf8");
const LAYOUT = readFileSync(new URL("../../main/resources/templates/fragments/layout.html", import.meta.url), "utf8");
const PAGE = "/problems/library-management-db";
const DRAFT = "smde_answer:" + PAGE;
const ANSWER = "Tables: Book, Member, Loan. ".repeat(10);

class El {
    constructor(tag) {
        this.tag = tag;
        this.children = [];
        this.listeners = {};
        this.dataset = {};
        this.textContent = "";
    }
    append(...nodes) { this.children.push(...nodes); }
    appendChild(node) { this.children.push(node); }
    replaceChildren(...nodes) { this.children = nodes; }
    setAttribute(name, value) { this[name] = value; }
    getAttribute(name) { return this[name] ?? null; }
    addEventListener(type, fn) { (this.listeners[type] ??= []).push(fn); }
    fire(type, evt) { (this.listeners[type] ?? []).forEach((fn) => fn(evt)); }
    querySelectorAll() { return []; }
    text() { return this.textContent + this.children.map((c) => typeof c === "string" ? c : c.text()).join(""); }
    find(tag) { return this.children.flatMap((c) => typeof c === "string" ? [] : [...(c.tag === tag ? [c] : []), ...c.find(tag)]); }
}

function openProblemPage() {
    const store = new Map();
    const localStorage = {
        getItem: (k) => store.get(k) ?? null, setItem: (k, v) => store.set(k, v), removeItem: (k) => store.delete(k),
    };
    const form = new El("form");
    form["hx-post"] = PAGE + "/attempts";
    form["hx-target"] = "#result";
    form.matches = (selector) => selector === "form[hx-post]";
    const answer = new El("textarea");
    const result = new El("div");
    const document = new El("document");
    document.getElementById = (id) => ({ answer })[id] ?? null;
    document.querySelector = (selector) => selector === "#result" ? result : null;
    document.createElement = (tag) => new El(tag);
    const timers = new Map();
    let editor;

    /** Like EasyMDE 2.x: saves on a timer after a change, and forgets the draft on every submit of the form. */
    class EasyMDE {
        constructor(options) {
            editor = this;
            this.options = options;
            this.text = "";
            this.codemirror = { on() {} };
            form.addEventListener("submit", () => localStorage.removeItem(this.key()));
        }
        key() { return "smde_" + this.options.autosave.uniqueId; }
        value() { return this.text; }
        type(text) {
            this.text = text;
            this._autosave_timeout = timers.size + 1;
            timers.set(this._autosave_timeout, () => this.autosave());
        }
        autosave() { localStorage.setItem(this.key(), this.text); }
        clearAutosavedValue() { localStorage.removeItem(this.key()); }
    }

    vm.runInNewContext(APP_JS, {
        document, window: {}, location: { pathname: PAGE }, localStorage, EasyMDE, console,
        clearTimeout: (id) => timers.delete(id),
    });
    document.fire("DOMContentLoaded", {});
    return {
        store, result, document, form,
        options: editor.options,
        type: (text) => editor.type(text),
        tick: () => { timers.forEach((fn) => fn()); timers.clear(); },
        submit() {
            const evt = { target: form };
            form.fire("submit", evt);
            document.fire("submit", evt); // bubbles
        },
        answered(status, headers = {}) {
            const xhr = { status, getResponseHeader: (name) => headers[name] ?? null };
            const evt = { target: form, detail: { elt: form, xhr } };
            document.fire("htmx:afterRequest", evt);
            if (status >= 400) document.fire("htmx:responseError", evt);
        },
        unreachable() {
            const evt = { target: form, detail: { elt: form, xhr: { status: 0, getResponseHeader: () => null } } };
            document.fire("htmx:afterRequest", evt);
            document.fire("htmx:sendError", evt);
        },
    };
}

test("the draft is still there while a submission is on its way", () => {
    const page = openProblemPage();
    page.type(ANSWER);
    page.submit();
    assert.equal(page.store.get(DRAFT), ANSWER);
});

test("a lost session keeps the draft, says so, and links to a sign-in that comes back to the problem", () => {
    const page = openProblemPage();
    page.type(ANSWER);
    page.submit();
    page.answered(403);
    assert.equal(page.store.get(DRAFT), ANSWER);
    assert.match(page.result.text(), /session has ended/);
    assert.match(page.result.text(), /saved as a draft/);
    assert.equal(page.result.find("a")[0].href, "/login?next=" + encodeURIComponent(PAGE));
});

test("a server error and a dead connection keep the draft and say so", () => {
    for (const fail of [(p) => p.answered(500), (p) => p.unreachable()]) {
        const page = openProblemPage();
        page.type(ANSWER);
        page.submit();
        fail(page);
        assert.equal(page.store.get(DRAFT), ANSWER);
        assert.match(page.result.text(), /error 500|couldn't be reached/);
    }
});

test("a refusal with a message (too short, daily limit) keeps the draft and leaves the server's message alone", () => {
    const page = openProblemPage();
    page.type(ANSWER);
    page.submit();
    page.answered(200);
    assert.equal(page.store.get(DRAFT), ANSWER);
    assert.equal(page.result.children.length, 0);
});

test("the page never claims a draft that the browser did not keep", () => {
    const page = openProblemPage();
    page.type(ANSWER);
    page.submit();
    page.store.clear(); // e.g. storage is blocked
    page.answered(500);
    assert.doesNotMatch(page.result.text(), /saved as a draft/);
    assert.match(page.result.text(), /[Cc]opy/);
});

test("an accepted answer removes the draft for good, also when it was typed in the last seconds", () => {
    const page = openProblemPage();
    page.type(ANSWER);
    page.submit();
    page.answered(200, { "HX-Push-Url": "/attempts/7" });
    page.tick(); // the editor's pending autosave
    assert.equal(page.store.has(DRAFT), false);
});

test("a failed background poll says nothing", () => {
    const page = openProblemPage();
    const poller = new El("div");
    poller.matches = () => false;
    page.document.fire("htmx:responseError", { target: poller, detail: { elt: poller, xhr: { status: 500 } } });
    assert.equal(page.result.children.length, 0);
});

test("htmx keeps no copy of pages in the browser, and Back loads the page again", () => {
    const config = JSON.parse(LAYOUT.match(/<meta name="htmx-config" content='([^']+)'/)?.[1] ?? "{}");
    assert.equal(config.historyCacheSize, 0);
    assert.equal(config.refreshOnHistoryMiss, true);
});

// What the sanitizer lets through needs a real DOM; this only checks that the editor uses it.
test("the editor's preview does not show the text's raw HTML as it is", () => {
    assert.equal(openProblemPage().options.renderingConfig?.sanitizerFunction?.name, "sanitizePreview");
});

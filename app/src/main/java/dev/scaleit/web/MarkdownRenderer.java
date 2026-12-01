package dev.scaleit.web;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.NodeRenderer;
import org.commonmark.renderer.html.HtmlNodeRendererContext;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.renderer.html.HtmlWriter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Renders user- and LLM-written Markdown to HTML for th:utext.
 * escapeHtml + sanitizeUrls mean raw <script> tags and javascript: links
 * are neutralised, so answers can't inject markup into the page.
 * ```mermaid fences render as <code class="language-mermaid">; app.js turns those into diagrams.
 */
@Component("markdown")
public class MarkdownRenderer {

    private final Parser parser;
    private final HtmlRenderer renderer;

    public MarkdownRenderer() {
        List<Extension> extensions = List.of(TablesExtension.create());
        this.parser = Parser.builder().extensions(extensions).build();
        this.renderer = HtmlRenderer.builder()
                .extensions(extensions)
                .escapeHtml(true)
                .sanitizeUrls(true)
                .nodeRendererFactory(LineBreakTagRenderer::new)
                .build();
    }

    /**
     * Models write "<br>" inside table cells (Markdown has no other way to start a new line there).
     * With escapeHtml on, that showed up as literal "&lt;br&gt;" text. This renders exactly the tags
     * <br>, <br/> and <br /> as a line break and leaves every other inline HTML tag escaped as before.
     */
    private static final class LineBreakTagRenderer implements NodeRenderer {
        private static final Pattern BR = Pattern.compile("(?i)<br\\s*/?>");
        private final HtmlWriter html;

        LineBreakTagRenderer(HtmlNodeRendererContext context) {
            this.html = context.getWriter();
        }

        @Override
        public Set<Class<? extends Node>> getNodeTypes() {
            return Set.of(HtmlInline.class);
        }

        @Override
        public void render(Node node) {
            String literal = ((HtmlInline) node).getLiteral();
            if (BR.matcher(literal).matches()) {
                html.raw("<br>");
            } else {
                html.text(literal);
            }
        }
    }

    public String render(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        return renderer.render(parser.parse(markdown));
    }
}

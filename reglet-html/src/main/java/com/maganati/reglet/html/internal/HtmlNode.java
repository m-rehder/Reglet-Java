package com.maganati.reglet.html.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A node of the tree the tolerant HTML parser builds: an element (name set) or a text. */
public final class HtmlNode {
    public final String name;
    public String text = "";
    public final Map<String, String> attributes = new LinkedHashMap<>();
    public final List<HtmlNode> children = new ArrayList<>();
    public final HtmlNode parent;

    /** The element's place in document order, set while the stylesheet is applied. */
    public int index;

    public HtmlNode(String name, HtmlNode parent) {
        this.name = name;
        this.parent = parent;
    }

    public static HtmlNode text(String text, HtmlNode parent) {
        HtmlNode node = new HtmlNode(null, parent);
        node.text = text;
        return node;
    }

    public boolean isText() {
        return name == null;
    }

    public String attribute(String key) {
        return attributes.get(key);
    }

    public String textContent() {
        StringBuilder builder = new StringBuilder();
        Deque<HtmlNode> stack = new ArrayDeque<>();
        stack.push(this);
        while (!stack.isEmpty()) {
            HtmlNode node = stack.pop();
            if (node.isText()) {
                builder.append(node.text);
            } else if (node == this || !"style".equals(node.name)) { // a stylesheet is no text of its parent
                for (int i = node.children.size() - 1; i >= 0; i--) {
                    stack.push(node.children.get(i));
                }
            }
        }
        return builder.toString();
    }
}

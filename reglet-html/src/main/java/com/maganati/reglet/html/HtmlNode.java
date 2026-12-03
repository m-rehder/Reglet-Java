package com.maganati.reglet.html;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A node of the tree the tolerant HTML parser builds: an element (name set) or a text. */
final class HtmlNode {
    final String name;
    String text = "";
    final Map<String, String> attributes = new LinkedHashMap<>();
    final List<HtmlNode> children = new ArrayList<>();
    final HtmlNode parent;

    /** The element's place in document order, set while the stylesheet is applied. */
    int index;

    HtmlNode(String name, HtmlNode parent) {
        this.name = name;
        this.parent = parent;
    }

    static HtmlNode text(String text, HtmlNode parent) {
        HtmlNode node = new HtmlNode(null, parent);
        node.text = text;
        return node;
    }

    boolean isText() {
        return name == null;
    }

    String attribute(String key) {
        return attributes.get(key);
    }

    String textContent() {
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

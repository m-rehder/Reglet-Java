package com.maganati.reglet.css;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The paper and margins of the options, and the {@code @page} rules in document order. */
final class CssPageSetup {
    private record Key(boolean first, boolean right, String name) {}

    private final CssPageBox initial;
    final List<CssPageRule> rules;
    private final Map<Key, CssPageBox> boxes = new HashMap<>();

    CssPageSetup(CssPageBox initial, List<CssPageRule> rules) {
        this.initial = initial;
        this.rules = rules;
    }

    /**
     * The paper and margins of the page at {@code index} named {@code name}: {@code size} and {@code margin} of the rules that
     * apply, by specificity and then in document order (3.4); the page area keeps at least an inch in each direction.
     */
    CssPageBox box(int index, String name) {
        return boxes.computeIfAbsent(new Key(index == 0, index % 2 == 0, name), key -> resolve(index, name));
    }

    private CssPageBox resolve(int index, String name) {
        var size = new double[] {initial.width(), initial.height()};

        // Margins are kept as written and resolved against the width the page ends with.
        var words = new String[4];
        var applying = rules.stream().filter(rule -> !rule.pageBox().isEmpty() && rule.matches(index, name)).sorted(Comparator.comparingInt(CssPageRule::specificity)).toList();
        for (var rule : applying) {
            for (var declaration : rule.pageBox()) {
                var parts = CssValues.words(CssValues.lower(declaration.getValue()));
                var lengths = !parts.isEmpty() && parts.stream().allMatch(part -> CssPage.length(part, 0) != null);
                switch (declaration.getKey()) {
                    case "size" -> size = CssPage.size(parts, size[0], size[1]);
                    case "margin" -> {
                        if (lengths && parts.size() <= 4) {
                            for (var side = 0; side < 4; side++) {
                                words[side] = parts.get(CssCascade.valueOf(side, parts.size()));
                            }
                        }
                    }
                    case "margin-top", "margin-right", "margin-bottom", "margin-left" -> {
                        if (lengths && parts.size() == 1) {
                            words[CssCascade.side(declaration.getKey())] = parts.get(0);
                        }
                    }
                    default -> {}
                }
            }
        }

        var width = Math.clamp(size[0], 72.0, 14_400);
        var height = Math.clamp(size[1], 72.0, 14_400);
        var sides = new double[] {initial.top(), initial.right(), initial.bottom(), initial.left()};
        for (var i = 0; i < 4; i++) {
            if (words[i] != null) {
                sides[i] = CssPage.length(words[i], width);
            }
        }

        if (sides[1] + sides[3] > width - 72) {
            sides[1] = sides[3] = (width - 72) / 2;
        }

        if (sides[0] + sides[2] > height - 72) {
            sides[0] = sides[2] = (height - 72) / 2;
        }

        return new CssPageBox(width, height, sides[0], sides[1], sides[2], sides[3]);
    }
}

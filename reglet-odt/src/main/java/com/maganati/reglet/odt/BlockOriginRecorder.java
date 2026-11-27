package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records which top-level {@code content.xml} element produced each model block while reading an ODT (AF12). A
 * paragraph with an inline frame produces a paragraph block and one or more image blocks; all of them share the same
 * source index, so the writer can decide atomically whether the whole source element may be re-emitted verbatim.
 */
final class BlockOriginRecorder {
    private final Map<Block, Integer> origins = new IdentityHashMap<>();
    private int next;

    /** The recorded source index per block, keyed by reference identity. */
    Map<Block, Integer> origins() {
        return origins;
    }

    /** Reserves the index of the next top-level source element. */
    int next() {
        return next++;
    }

    /** Assigns the source index to the blocks one element produced. */
    void record(List<Block> blocks, int first, int origin) {
        for (int index = first; index < blocks.size(); index++) {
            origins.put(blocks.get(index), origin);
        }
    }
}

package io.github.mrehder.reglet.internal;

/** Unicode bidi class (UAX #9); the ordinals correspond to the generated table. Internal API. */
public enum BidiClass {
    L, R, AL, EN, ES, ET, AN, CS, NSM, BN, B, S, WS, ON, LRE, RLE, LRO, RLO, PDF, LRI, RLI, FSI, PDI;

    private static final BidiClass[] VALUES = values();

    static BidiClass of(int value) {
        return VALUES[value];
    }
}

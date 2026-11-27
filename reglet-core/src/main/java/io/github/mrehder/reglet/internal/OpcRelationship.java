package io.github.mrehder.reglet.internal;

/**
 * A single OPC relationship. Internal API.
 *
 * @param id unique ID within the source part
 * @param type the relationship type (URI)
 * @param target target part or external address
 * @param targetMode optional {@code External} for external targets, or {@code null}
 */
public record OpcRelationship(String id, String type, String target, String targetMode) {
    /** Creates an internal relationship. */
    public OpcRelationship(String id, String type, String target) {
        this(id, type, target, null);
    }
}

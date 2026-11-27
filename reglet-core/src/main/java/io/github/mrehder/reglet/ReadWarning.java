package io.github.mrehder.reglet;

/**
 * A warning that arose when reading (unmappable content element).
 *
 * @param message the message
 */
public record ReadWarning(String message) {}

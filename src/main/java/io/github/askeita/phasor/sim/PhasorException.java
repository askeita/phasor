package io.github.askeita.phasor.sim;

/** Unchecked error whose message is shown verbatim to the LLM client, so it must be actionable. */
public class PhasorException extends RuntimeException {
    public PhasorException(String message) {
        super(message);
    }
}

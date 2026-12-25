package com.getpcpanel.agent;

/** Something an agent asked for that can't be done, with a message that tells it why. */
public class AgentException extends RuntimeException {
    public AgentException(String message) {
        super(message);
    }
}

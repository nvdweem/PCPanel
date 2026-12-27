package dev.niels.wavelink.impl.rpc;

import lombok.Getter;
import lombok.Setter;
import tools.jackson.databind.JsonNode;

@Getter
@Setter
public final class JsonRpcResponse implements JsonRpcMessage {
    private String jsonrpc;
    private Long id;
    private JsonNode result;
    private ErrorDetail error;

    @Getter
    @Setter
    public static class ErrorDetail {
        private int code;
        private String message;
        private JsonNode data;
    }
}

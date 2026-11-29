package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonSyntaxException;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import ru.practicum.moviehub.api.ErrorResponse;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

public abstract class BaseHttpHandler implements HttpHandler {
    private static final Gson GSON = new Gson();
    private static final String JSON_UTF_8 = "application/json; charset=UTF-8";

    protected void sendJson(HttpExchange exchange, int statusCode, Object body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", JSON_UTF_8);
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(statusCode, -1);
            return;
        }
        byte[] json = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(statusCode, json.length);
        exchange.getResponseBody().write(json);
    }

    protected void sendError(HttpExchange exchange, int statusCode, String message) throws IOException {
        sendJson(exchange, statusCode, new ErrorResponse(message));
    }

    protected void sendNoContent(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", JSON_UTF_8);
        exchange.sendResponseHeaders(204, -1);
    }

    protected JsonElement readJson(HttpExchange exchange) throws IOException {
        Reader input = new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8.newDecoder());
        try (JsonReader reader = new JsonReader(new JsonLiteralReader(input))) {
            JsonElement body = GSON.getAdapter(JsonElement.class).read(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new MalformedJsonException("Ожидается один JSON-документ");
            }
            return body;
        } catch (EOFException | MalformedJsonException | CharacterCodingException | NumberFormatException e) {
            throw new JsonSyntaxException("Некорректный JSON", e);
        }
    }

    // Gson 2.10.1 допускает неверный регистр литералов и некоторые ошибки внутри строк.
    private static final class JsonLiteralReader extends Reader {
        private final Reader input;
        private boolean inString;
        private boolean escaped;
        private char previous;

        private JsonLiteralReader(Reader input) {
            this.input = input;
        }

        @Override
        public int read(char[] buffer, int offset, int length) throws IOException {
            int count = input.read(buffer, offset, length);
            for (int index = offset; index < offset + count; index++) {
                validate(buffer[index]);
            }
            return count;
        }

        private void validate(char character) throws MalformedJsonException {
            if (escaped) {
                if ("\"\\/bfnrtu".indexOf(character) < 0) {
                    throw new MalformedJsonException("Некорректная escape-последовательность");
                }
                escaped = false;
            } else if (character == '"') {
                inString = !inString;
            } else if (inString) {
                if (character < ' ') {
                    throw new MalformedJsonException("Управляющий символ внутри строки");
                }
                escaped = character == '\\';
            } else if (Character.isUpperCase(character)) {
                // Вне строк заглавная E разрешена после цифры в экспоненциальной записи числа.
                if (character != 'E' || !Character.isDigit(previous)) {
                    throw new MalformedJsonException("Литералы true, false и null пишутся в нижнем регистре");
                }
            }
            previous = character;
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }
}

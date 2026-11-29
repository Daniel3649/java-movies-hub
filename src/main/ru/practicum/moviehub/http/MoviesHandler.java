package ru.practicum.moviehub.http;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import ru.practicum.moviehub.api.ErrorResponse;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.io.IOException;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class MoviesHandler extends BaseHttpHandler {
    static final String PATH = "/movies";

    private static final String MOVIE_PATH_PREFIX = PATH + "/";
    private static final int MIN_YEAR = 1888;
    private static final int MAX_TITLE_LENGTH = 100;
    private static final String VALIDATION_ERROR = "Ошибка валидации";
    private static final Pattern JSON_CONTENT_TYPE = Pattern.compile(
            "application/json(?:\\s*;\\s*charset\\s*=\\s*(?:UTF-8|\"UTF-8\"))?",
            Pattern.CASE_INSENSITIVE
    );

    private final MoviesStore store;

    MoviesHandler(MoviesStore store) {
        this.store = store;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (PATH.equals(path)) {
                handleCollection(exchange);
            } else if (isMoviePath(path)) {
                handleMovie(exchange, path.substring(MOVIE_PATH_PREFIX.length()));
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        }
    }

    private boolean isMoviePath(String path) {
        int idStart = MOVIE_PATH_PREFIX.length();
        return path.startsWith(MOVIE_PATH_PREFIX) && path.length() > idStart && path.indexOf('/', idStart) == -1;
    }

    private void handleCollection(HttpExchange exchange) throws IOException {
        switch (exchange.getRequestMethod()) {
            case "GET" -> sendJson(exchange, 200, store.findAll());
            case "POST" -> createMovie(exchange);
            default -> sendMethodNotAllowed(exchange, "GET, POST");
        }
    }

    private void handleMovie(HttpExchange exchange, String idText) throws IOException {
        String method = exchange.getRequestMethod();
        boolean isGet = "GET".equals(method);
        if (!isGet && !"DELETE".equals(method)) {
            sendMethodNotAllowed(exchange, "GET, DELETE");
            return;
        }

        int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            sendJson(exchange, 400, new ErrorResponse("Некорректный ID"));
            return;
        }

        if (isGet) {
            Movie movie = store.findById(id);
            if (movie != null) {
                sendJson(exchange, 200, movie);
                return;
            }
        } else if (store.deleteById(id)) {
            sendNoContent(exchange);
            return;
        }
        sendJson(exchange, 404, new ErrorResponse("Фильм не найден"));
    }

    private void sendMethodNotAllowed(HttpExchange exchange, String allowedMethods) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowedMethods);
        exchange.sendResponseHeaders(405, -1);
    }

    private void createMovie(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !JSON_CONTENT_TYPE.matcher(contentType.strip()).matches()) {
            sendJson(exchange, 415, new ErrorResponse("Ожидается Content-Type application/json в UTF-8"));
            return;
        }

        JsonElement body;
        try {
            body = readJson(exchange);
        } catch (JsonSyntaxException e) {
            sendJson(exchange, 400, new ErrorResponse("Некорректный JSON"));
            return;
        }
        if (!(body instanceof JsonObject movie)) {
            sendJson(exchange, 422, new ErrorResponse(VALIDATION_ERROR, List.of("тело запроса должно быть JSON-объектом")));
            return;
        }

        List<String> details = new ArrayList<>();
        String title = readTitle(movie.get("title"));
        if (title == null || title.isBlank()) {
            details.add("название должно быть непустой строкой");
        } else if (title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH) {
            details.add("название должно быть не длиннее " + MAX_TITLE_LENGTH + " символов");
        }

        int maxYear = Year.now().getValue() + 1;
        Integer year = readYear(movie.get("year"));
        if (year == null || year < MIN_YEAR || year > maxYear) {
            details.add("год должен быть целым числом от " + MIN_YEAR + " до " + maxYear + " включительно");
        }

        if (!details.isEmpty()) {
            sendJson(exchange, 422, new ErrorResponse(VALIDATION_ERROR, details));
            return;
        }
        sendJson(exchange, 201, store.add(title, year));
    }

    private String readTitle(JsonElement value) {
        if (value instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getAsString();
        }
        return null;
    }

    private Integer readYear(JsonElement value) {
        if (value instanceof JsonPrimitive primitive && primitive.isNumber()) {
            try {
                return primitive.getAsBigDecimal().intValueExact();
            } catch (NumberFormatException | ArithmeticException e) {
                return null;
            }
        }
        return null;
    }
}

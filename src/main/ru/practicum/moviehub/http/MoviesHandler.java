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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class MoviesHandler extends BaseHttpHandler {
    private static final String PATH = "/movies";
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
                sendError(exchange, 404, "Маршрут не найден");
            }
        }
    }

    private boolean isMoviePath(String path) {
        int idStart = MOVIE_PATH_PREFIX.length();
        return path.startsWith(MOVIE_PATH_PREFIX) && path.length() > idStart && path.indexOf('/', idStart) == -1;
    }

    private void handleCollection(HttpExchange exchange) throws IOException {
        switch (exchange.getRequestMethod()) {
            case "GET" -> getMovies(exchange);
            case "POST" -> createMovie(exchange);
            default -> sendMethodNotAllowed(exchange, "GET, POST");
        }
    }

    private void getMovies(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null || query.isEmpty()) {
            sendJson(exchange, 200, store.findAll());
            return;
        }

        Integer year = parseQueryYear(query);
        if (year == null) {
            sendError(exchange, 400, "Некорректный параметр запроса — 'year'");
            return;
        }
        sendJson(exchange, 200, store.findByYear(year));
    }

    private Integer parseQueryYear(String query) {
        Integer year = null;
        try {
            for (String parameter : query.split("&")) {
                String[] pair = parameter.split("=", 2);
                if (!"year".equals(URLDecoder.decode(pair[0], StandardCharsets.UTF_8))) {
                    continue;
                }
                if (year != null || pair.length != 2) {
                    return null;
                }
                year = Integer.valueOf(URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return year;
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
            sendError(exchange, 400, "Некорректный ID");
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
        sendError(exchange, 404, "Фильм не найден");
    }

    private void sendMethodNotAllowed(HttpExchange exchange, String allowedMethods) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowedMethods);
        sendError(exchange, 405, "Метод не поддерживается");
    }

    private void createMovie(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !JSON_CONTENT_TYPE.matcher(contentType.strip()).matches()) {
            sendError(exchange, 415, "Ожидается Content-Type application/json в UTF-8");
            return;
        }

        JsonElement body;
        try {
            body = readJson(exchange);
        } catch (JsonSyntaxException e) {
            sendError(exchange, 400, "Некорректный JSON");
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

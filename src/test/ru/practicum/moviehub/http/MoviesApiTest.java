package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Year;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MoviesApiTest {
    private static final Gson GSON = new Gson();
    private static final Type MOVIES_TYPE = new ListOfMoviesTypeToken().getType();
    private static final String JSON = "application/json";
    private static final String JSON_UTF_8 = "application/json; charset=UTF-8";
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final MoviesStore STORE = new MoviesStore();

    private static MoviesServer server;
    private static HttpClient client;

    @BeforeAll
    static void beforeAll() {
        client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
        server = new MoviesServer(STORE, 0);
        server.start();
    }

    @BeforeEach
    void beforeEach() {
        STORE.clear();
    }

    @AfterAll
    static void afterAll() {
        if (server != null) {
            server.stop();
        }
        if (client != null) {
            client.close();
        }
    }

    @Test
    void getMovies_whenEmpty_returnsEmptyArray() throws Exception {
        HttpResponse<String> response = getMovies();

        assertJsonResponse(200, response);
        assertEquals(List.of(), GSON.fromJson(response.body(), MOVIES_TYPE));
    }

    @Test
    void getMovies_whenMovieExists_returnsStoredMovie() throws Exception {
        Movie expected = STORE.add("Солярис", 1972);
        HttpResponse<String> response = getMovies();

        assertEquals(200, response.statusCode());
        List<Movie> movies = GSON.fromJson(response.body(), MOVIES_TYPE);
        assertEquals(1, movies.size());
        Movie actual = movies.getFirst();
        assertEquals(expected.getId(), actual.getId());
        assertEquals("Солярис", actual.getTitle());
        assertEquals(1972, actual.getYear());
    }

    @Test
    void postMovies_whenValid_createsMovieAndReturnsItInList() throws Exception {
        String title = "Солярис \"1972\"";
        HttpResponse<String> response = postMovie(JSON, movieJson(title, 1972));

        assertJsonResponse(201, response);
        JsonObject created = GSON.fromJson(response.body(), JsonObject.class);
        assertTrue(created.get("id").getAsJsonPrimitive().isNumber());
        assertTrue(created.get("id").getAsInt() > 0);
        assertEquals(title, created.get("title").getAsString());
        assertEquals(1972, created.get("year").getAsInt());

        HttpResponse<String> listResponse = getMovies();
        assertJsonResponse(200, listResponse);
        JsonArray movies = GSON.fromJson(listResponse.body(), JsonArray.class);
        assertEquals(1, movies.size());
        assertEquals(created, movies.get(0));
    }

    @ParameterizedTest
    @MethodSource("validYearBoundaries")
    void postMovies_whenTitleAndYearMeetLimits_createsMovie(int year) throws Exception {
        HttpResponse<String> response = postMovie(JSON_UTF_8, movieJson("🎬".repeat(100), year));

        assertJsonResponse(201, response);
    }

    private static IntStream validYearBoundaries() {
        return IntStream.of(1888, Year.now().getValue() + 1);
    }

    @ParameterizedTest
    @MethodSource("invalidMovies")
    void postMovies_whenMovieIsInvalid_returnsValidationError(String body) throws Exception {
        HttpResponse<String> response = postMovie(JSON, body);

        assertValidationError(response, 1);
    }

    private static Stream<String> invalidMovies() {
        return Stream.of(
                movieJson("", 1972),
                movieJson("   ", 1972),
                movieJson("🎬".repeat(101), 1972),
                movieJson("Солярис", 1887),
                movieJson("Солярис", Year.now().getValue() + 2),
                "{\"year\":1972}",
                "{\"title\":\"Солярис\"}",
                "{\"title\":42,\"year\":1972}",
                "{\"title\":\"Солярис\",\"year\":\"1972\"}",
                "{\"title\":\"Солярис\",\"year\":1972.5}",
                "[]"
        );
    }

    @Test
    void postMovies_whenBothFieldsAreInvalid_returnsBothDetailsAndKeepsStoreEmpty() throws Exception {
        HttpResponse<String> response = postMovie(JSON, movieJson("", 1887));

        assertValidationError(response, 2);
        assertEquals(List.of(), GSON.fromJson(getMovies().body(), MOVIES_TYPE));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"text/plain", "application/jsonp", "application/json; charset=ISO-8859-1"})
    void postMovies_whenContentTypeIsUnsupported_returns415(String contentType) throws Exception {
        HttpResponse<String> response = postMovie(contentType, movieJson("Солярис", 1972));

        assertJsonResponse(415, response);
        assertFalse(GSON.fromJson(response.body(), JsonObject.class).get("error").getAsString().isBlank());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "{} {}", "{title:\"Солярис\",\"year\":1972}", "{\"year\":1972,}",
            "{\"title\":\"a\nb\",\"year\":1972}", "{\"title\":\"a\\'b\",\"year\":1972}",
            "{\"title\":\"\\u000g\",\"year\":1972}"
    })
    void postMovies_whenJsonIsMalformed_returns400(String body) throws Exception {
        HttpResponse<String> response = postMovie(JSON, body);

        assertJsonResponse(400, response);
        assertFalse(GSON.fromJson(response.body(), JsonObject.class).get("error").getAsString().isBlank());
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRUE", "FALSE", "NULL", "truE", "falsE", "nUll"})
    void postMovies_whenLiteralHasWrongCase_returns400AndKeepsStoreEmpty(String literal) throws Exception {
        String body = "{\"title\":\"Солярис\",\"year\":1972,\"extra\":[" + literal + "]}";

        assertJsonError(400, "Некорректный JSON", postMovie(JSON, body));
        assertEquals(List.of(), GSON.fromJson(getMovies().body(), MOVIES_TYPE));
    }

    @Test
    void postMovies_acceptsLowercaseLiteralsUppercaseExponentAndQuotedText() throws Exception {
        String body = "{\"title\":\"TRUE FALSE NULL\",\"year\":1.972E3,\"extra\":[true,false,null]}";

        HttpResponse<String> response = postMovie(JSON, body);

        assertJsonResponse(201, response);
        Movie created = GSON.fromJson(response.body(), Movie.class);
        assertEquals("TRUE FALSE NULL", created.getTitle());
        assertEquals(1972, created.getYear());
    }

    @Test
    void getMovie_whenIdExists_returnsRequestedMovie() throws Exception {
        STORE.add("Солярис", 1972);
        Movie expected = STORE.add("Сталкер", 1979);

        HttpResponse<String> response = requestMovieById("GET", Integer.toString(expected.getId()));

        assertJsonResponse(200, response);
        assertEquals(GSON.toJsonTree(expected), GSON.fromJson(response.body(), JsonObject.class));
    }

    @Test
    void deleteMovie_whenIdExists_removesOnlyThatMovie() throws Exception {
        Movie deleted = STORE.add("Солярис", 1972);
        Movie remaining = STORE.add("Сталкер", 1979);
        String id = Integer.toString(deleted.getId());

        HttpResponse<String> response = requestMovieById("DELETE", id);

        assertJsonResponse(204, response);
        assertEquals("", response.body());
        assertJsonError(404, "Фильм не найден", requestMovieById("GET", id));
        assertJsonError(404, "Фильм не найден", requestMovieById("DELETE", id));

        HttpResponse<String> listResponse = getMovies();
        assertJsonResponse(200, listResponse);
        assertEquals(GSON.toJsonTree(List.of(remaining)), GSON.fromJson(listResponse.body(), JsonArray.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "DELETE"})
    void movieById_whenIdIsAbsent_returns404(String method) throws Exception {
        assertJsonError(404, "Фильм не найден", requestMovieById(method, "42"));
    }

    @ParameterizedTest
    @CsvSource({"GET,abc", "DELETE,abc", "GET,2147483648", "DELETE,2147483648"})
    void movieById_whenIdIsInvalid_returns400(String method, String id) throws Exception {
        assertJsonError(400, "Некорректный ID", requestMovieById(method, id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"year=1972", "source=archive&y%65ar=%31%39%37%32"})
    void getMovies_whenYearMatches_returnsOnlyMoviesFromThatYear(String query) throws Exception {
        Movie first = STORE.add("Солярис", 1972);
        STORE.add("Сталкер", 1979);
        Movie second = STORE.add("Крёстный отец", 1972);

        HttpResponse<String> response = getMoviesWithQuery(query);

        assertJsonResponse(200, response);
        assertEquals(GSON.toJsonTree(List.of(first, second)), GSON.fromJson(response.body(), JsonArray.class));
    }

    @Test
    void getMovies_whenYearHasNoMatches_returnsEmptyArray() throws Exception {
        STORE.add("Солярис", 1972);

        HttpResponse<String> response = getMoviesWithQuery("year=1979");

        assertJsonResponse(200, response);
        assertEquals(List.of(), GSON.fromJson(response.body(), MOVIES_TYPE));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "year", "year=", "year=abc", "year=1972.5", "year=2147483648", "month=1972",
            "year=1972&year=1979", "year=1972%26source=archive"
    })
    void getMovies_whenYearQueryIsInvalid_returns400(String query) throws Exception {
        assertJsonError(400, "Некорректный параметр запроса — 'year'", getMoviesWithQuery(query));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/missing", "/movies-other", "/movies/1/details"})
    void get_whenRouteIsUnknown_returnsJson404(String path) throws Exception {
        assertJsonError(404, "Маршрут не найден", send(request(path).GET().build()));
    }

    @ParameterizedTest
    @CsvSource({"PUT, /movies, 'GET, POST'", "POST, /movies/1, 'GET, DELETE'"})
    void request_whenMethodIsUnsupported_returnsJson405(String method, String path, String allowedMethods)
            throws Exception {
        HttpResponse<String> response = send(request(path).method(method, HttpRequest.BodyPublishers.noBody()).build());

        assertJsonError(405, "Метод не поддерживается", response);
        assertEquals(allowedMethods, response.headers().firstValue("Allow").orElse(""));
    }

    @Test
    void head_whenMethodIsUnsupported_returns405WithoutBody() throws Exception {
        HttpResponse<String> response = send(moviesRequest().method("HEAD", HttpRequest.BodyPublishers.noBody()).build());

        assertJsonResponse(405, response);
        assertEquals("GET, POST", response.headers().firstValue("Allow").orElse(""));
        assertEquals("", response.body());
    }

    private static void assertJsonResponse(int statusCode, HttpResponse<String> response) {
        assertEquals(statusCode, response.statusCode());
        assertEquals(JSON_UTF_8, response.headers().firstValue("Content-Type").orElse(""));
    }

    private static void assertJsonError(int statusCode, String message, HttpResponse<String> response) {
        assertJsonResponse(statusCode, response);
        assertEquals(message, GSON.fromJson(response.body(), JsonObject.class).get("error").getAsString());
    }

    private static void assertValidationError(HttpResponse<String> response, int detailCount) {
        assertJsonResponse(422, response);
        JsonObject error = GSON.fromJson(response.body(), JsonObject.class);
        assertEquals("Ошибка валидации", error.get("error").getAsString());
        JsonArray details = error.getAsJsonArray("details");
        assertEquals(detailCount, details.size());
        for (var detail : details) {
            assertTrue(detail.getAsJsonPrimitive().isString());
            assertFalse(detail.getAsString().isBlank());
        }
    }

    private static String movieJson(String title, int year) {
        return GSON.toJson(Map.of("title", title, "year", year));
    }

    private HttpResponse<String> getMovies() throws Exception {
        return send(moviesRequest().GET().build());
    }

    private HttpResponse<String> getMoviesWithQuery(String query) throws Exception {
        return send(request("/movies?" + query).GET().build());
    }

    private HttpResponse<String> postMovie(String contentType, String body) throws Exception {
        HttpRequest.Builder request = moviesRequest().POST(HttpRequest.BodyPublishers.ofString(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        return send(request.build());
    }

    private HttpResponse<String> requestMovieById(String method, String id) throws Exception {
        return send(request("/movies/" + id).method(method, HttpRequest.BodyPublishers.noBody()).build());
    }

    private HttpRequest.Builder moviesRequest() {
        return request("/movies");
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.getPort() + path)).timeout(TIMEOUT);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}

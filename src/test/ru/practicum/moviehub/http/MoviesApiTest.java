package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class MoviesApiTest {
    private static final Gson GSON = new Gson();
    private static final Type MOVIES_TYPE = new ListOfMoviesTypeToken().getType();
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

        assertEquals(200, response.statusCode());
        assertEquals("application/json; charset=UTF-8", response.headers().firstValue("Content-Type").orElseThrow());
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

    private HttpResponse<String> getMovies() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.getPort() + "/movies"))
                .timeout(TIMEOUT)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}

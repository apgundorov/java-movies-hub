package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Year;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MoviesApiTest {
    private static final String BASE = "http://localhost:8080";
    private static final MoviesStore STORE = new MoviesStore();
    private static MoviesServer server;
    private static HttpClient client;

    @BeforeAll
    static void beforeAll() {
        server = new MoviesServer(STORE, 8080);
        server.start();
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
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
    }

    @Test
    void getMovies_whenEmpty_returnsEmptyArray() throws Exception {
        HttpResponse<String> resp = getMovies();

        assertEquals(200, resp.statusCode(), "GET /movies должен вернуть 200");
        assertEquals("application/json; charset=UTF-8",
                resp.headers().firstValue("Content-Type").orElse(""));
        assertEquals("[]", resp.body().trim(), "Ожидается пустой JSON-массив");
    }

    @Test
    void getMovies_whenStoreHasMovies_returnsStoredMovies() throws Exception {
        Movie first = STORE.add("Сталкер", 1979);
        Movie second = STORE.add("Солярис", 1972);

        HttpResponse<String> resp = getMovies();

        assertEquals(200, resp.statusCode());
        List<Movie> movies = new Gson().fromJson(resp.body(), new ListOfMoviesTypeToken());
        assertEquals(List.of(first, second), movies);
    }

    @Test
    void postMovies_whenValid_createsMovieWithId() throws Exception {
        HttpResponse<String> response = postMovie(movieJson("Сталкер", 1979));
        assertStatusAndContentType(201, response);

        JsonObject movie = JsonParser.parseString(response.body()).getAsJsonObject();
        long id = movie.get("id").getAsLong();
        assertTrue(id > 0);
        assertEquals("Сталкер", movie.get("title").getAsString());
        assertEquals(1979, movie.get("year").getAsInt());
        assertEquals(movie, JsonParser.parseString(request("GET", "/movies/" + id).body()));
    }

    @Test
    void postMovies_acceptsBoundaryValues() throws Exception {
        assertStatusAndContentType(201, postMovie(movieJson("x".repeat(100), 1888)));
        assertStatusAndContentType(201, postMovie(movieJson("Будущий фильм", Year.now().getValue() + 1)));
    }

    @Test
    void postMovies_reportsAllValidationFailures() throws Exception {
        HttpResponse<String> response = postMovie(movieJson(" ", 1887));
        JsonObject error = assertError(422, response);
        assertEquals("Ошибка валидации", error.get("error").getAsString());
        assertEquals(2, error.getAsJsonArray("details").size());
        assertEquals("[]", getMovies().body());
    }

    @Test
    void postMovies_rejectsLongTitleAndFutureYear() throws Exception {
        JsonObject titleError = assertError(422, postMovie(movieJson("x".repeat(101), 2000)));
        assertEquals(1, titleError.getAsJsonArray("details").size());
        JsonObject yearError = assertError(422, postMovie(movieJson("Фильм", Year.now().getValue() + 2)));
        assertEquals(1, yearError.getAsJsonArray("details").size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"title\":12,\"year\":2000}",
            "{\"title\":\"Фильм\",\"year\":\"2000\"}", "{\"title\":\"Фильм\",\"year\":2000.5}"})
    void postMovies_rejectsInvalidFieldTypes(String body) throws Exception {
        assertError(422, postMovie(body));
    }

    @Test
    void postMovies_rejectsUnsupportedContentType() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + "/movies"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(movieJson("Фильм", 2000)))
                .build();
        assertError(415, send(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "{title:'Фильм',year:2000}", "{}{}", "[]"})
    void postMovies_rejectsInvalidJson(String body) throws Exception {
        assertError(400, postMovie(body));
        assertEquals("[]", getMovies().body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "DELETE"})
    void movieById_rejectsInvalidIdAndReportsMissingMovie(String method) throws Exception {
        assertError(400, request(method, "/movies/abc"));
        assertError(404, request(method, "/movies/999"));
    }

    @Test
    void getMovieById_returnsStoredMovie() throws Exception {
        Movie movie = STORE.add("Солярис", 1972);
        HttpResponse<String> response = request("GET", "/movies/" + movie.id());
        assertStatusAndContentType(200, response);
        assertEquals(movie, new Gson().fromJson(response.body(), Movie.class));
    }

    @Test
    void deleteMovieById_removesMovieAndReturnsNoContent() throws Exception {
        Movie movie = STORE.add("Солярис", 1972);
        String path = "/movies/" + movie.id();

        HttpResponse<String> response = request("DELETE", path);
        assertStatusAndContentType(204, response);
        assertEquals("", response.body());
        assertError(404, request("GET", path));
    }

    @Test
    void getMovies_filtersByYearAndReturnsEmptyArrayWithoutMatches() throws Exception {
        Movie movie = STORE.add("Солярис", 1972);
        STORE.add("Сталкер", 1979);

        HttpResponse<String> response = request("GET", "/movies?year=1972");
        assertStatusAndContentType(200, response);
        assertEquals(List.of(movie), new Gson().fromJson(response.body(), new ListOfMoviesTypeToken()));
        HttpResponse<String> noMatches = request("GET", "/movies?year=2000");
        assertStatusAndContentType(200, noMatches);
        assertEquals("[]", noMatches.body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "", "2000&year=2001"})
    void getMovies_rejectsInvalidYearQuery(String year) throws Exception {
        assertError(400, request("GET", "/movies?year=" + year));
    }

    @Test
    void unsupportedMethods_returnAllowHeader() throws Exception {
        HttpResponse<String> list = request("PUT", "/movies");
        assertError(405, list);
        assertEquals("GET, POST", list.headers().firstValue("Allow").orElseThrow());

        HttpResponse<String> item = request("PUT", "/movies/1");
        assertError(405, item);
        assertEquals("GET, DELETE", item.headers().firstValue("Allow").orElseThrow());
    }

    private HttpResponse<String> getMovies() throws Exception {
        return request("GET", "/movies");
    }

    private HttpResponse<String> request(String method, String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build());
    }

    private HttpResponse<String> postMovie(String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + "/movies"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build());
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String movieJson(String title, int year) {
        JsonObject movie = new JsonObject();
        movie.addProperty("title", title);
        movie.addProperty("year", year);
        return movie.toString();
    }

    private void assertStatusAndContentType(int status, HttpResponse<String> response) {
        assertEquals(status, response.statusCode());
        assertEquals("application/json; charset=UTF-8", response.headers().firstValue("Content-Type").orElse(""));
    }

    private JsonObject assertError(int status, HttpResponse<String> response) {
        assertStatusAndContentType(status, response);
        JsonObject error = JsonParser.parseString(response.body()).getAsJsonObject();
        assertFalse(error.get("error").getAsString().isBlank());
        return error;
    }
}

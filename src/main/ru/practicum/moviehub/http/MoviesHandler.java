package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import ru.practicum.moviehub.api.ErrorResponse;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;

public class MoviesHandler extends BaseHttpHandler {
    private static final String MOVIE_PATH_PREFIX = "/movies/";
    private static final int FIRST_MOVIE_YEAR = 1888;
    private static final int MAX_TITLE_LENGTH = 100;
    private final Gson gson = new Gson();
    private final MoviesStore store;

    public MoviesHandler(MoviesStore store) {
        this.store = store;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        try (ex) {
            if ("/movies".equals(path)) {
                if (method.equalsIgnoreCase("GET")) {
                    listMovies(ex);
                } else if (method.equalsIgnoreCase("POST")) {
                    addMovie(ex);
                } else {
                    methodNotAllowed(ex, "GET, POST");
                }
            } else if (path.startsWith(MOVIE_PATH_PREFIX)
                    && path.length() > MOVIE_PATH_PREFIX.length()
                    && path.indexOf('/', MOVIE_PATH_PREFIX.length()) < 0) {
                handleMovie(ex, method, path.substring(MOVIE_PATH_PREFIX.length()));
            } else {
                sendError(ex, 404, "Путь не найден", null);
            }
        }
    }

    private void listMovies(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getRawQuery();
        Integer year = null;
        if (query != null && !query.isEmpty()) {
            try {
                for (String parameter : query.split("&", -1)) {
                    String[] pair = parameter.split("=", 2);
                    if (URLDecoder.decode(pair[0], StandardCharsets.UTF_8).equals("year")) {
                        if (pair.length != 2 || year != null) {
                            throw new IllegalArgumentException();
                        }
                        year = Integer.valueOf(URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
                    }
                }
                if (year == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) {
                sendError(ex, 400, "Некорректный параметр запроса — 'year'", null);
                return;
            }
        }

        List<Movie> movies = store.findAll();
        if (year != null) {
            int filterYear = year;
            movies = movies.stream().filter(movie -> movie.year() == filterYear).toList();
        }
        sendJson(ex, 200, gson.toJson(movies));
    }

    private void addMovie(HttpExchange ex) throws IOException {
        String contentType = ex.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            sendError(ex, 415, "Неподдерживаемый Content-Type", null);
            return;
        }

        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonElement json;
        try (JsonReader reader = new JsonReader(new StringReader(body))) {
            json = gson.getAdapter(JsonElement.class).read(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT || !json.isJsonObject()) {
                throw new IllegalStateException();
            }
        } catch (IOException | IllegalStateException e) {
            sendError(ex, 400, "Некорректный JSON", null);
            return;
        }

        JsonElement titleValue = json.getAsJsonObject().get("title");
        String title = titleValue != null && titleValue.isJsonPrimitive()
                && titleValue.getAsJsonPrimitive().isString() ? titleValue.getAsString() : "";
        Integer year = readYear(json.getAsJsonObject().get("year"));
        int lastYear = Year.now().getValue() + 1;
        List<String> details = new ArrayList<>();
        if (title.isBlank()) {
            details.add("название не должно быть пустым");
        } else if (title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH) {
            details.add("название должно содержать не более 100 символов");
        }
        if (year == null || year < FIRST_MOVIE_YEAR || year > lastYear) {
            details.add("год должен быть между " + FIRST_MOVIE_YEAR + " и " + lastYear);
        }
        if (!details.isEmpty()) {
            sendError(ex, 422, "Ошибка валидации", details);
            return;
        }
        sendJson(ex, 201, gson.toJson(store.add(title, year)));
    }

    private Integer readYear(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return null;
        }
    }

    private void handleMovie(HttpExchange ex, String method, String idValue) throws IOException {
        boolean get = method.equalsIgnoreCase("GET");
        if (!get && !method.equalsIgnoreCase("DELETE")) {
            methodNotAllowed(ex, "GET, DELETE");
            return;
        }

        long id;
        try {
            id = Long.parseLong(idValue);
        } catch (NumberFormatException e) {
            sendError(ex, 400, "Некорректный ID", null);
            return;
        }

        if (get) {
            Movie movie = store.findById(id).orElse(null);
            if (movie == null) {
                sendError(ex, 404, "Фильм не найден", null);
            } else {
                sendJson(ex, 200, gson.toJson(movie));
            }
        } else if (store.delete(id)) {
            sendNoContent(ex);
        } else {
            sendError(ex, 404, "Фильм не найден", null);
        }
    }

    private void methodNotAllowed(HttpExchange ex, String allowed) throws IOException {
        ex.getResponseHeaders().set("Allow", allowed);
        sendError(ex, 405, "Метод не поддерживается", null);
    }

    private void sendError(HttpExchange ex, int status, String error, List<String> details) throws IOException {
        sendJson(ex, status, gson.toJson(new ErrorResponse(error, details)));
    }
}

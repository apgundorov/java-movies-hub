package ru.practicum.moviehub.store;

import ru.practicum.moviehub.model.Movie;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class MoviesStore {
    private final Map<Long, Movie> movies = new LinkedHashMap<>();
    private long nextId = 1;

    public synchronized List<Movie> findAll() {
        return List.copyOf(movies.values());
    }

    public synchronized Movie add(String title, int year) {
        Movie movie = new Movie(nextId++, title, year);
        movies.put(movie.id(), movie);
        return movie;
    }

    public synchronized Optional<Movie> findById(long id) {
        return Optional.ofNullable(movies.get(id));
    }

    public synchronized boolean delete(long id) {
        return movies.remove(id) != null;
    }

    public synchronized void clear() {
        movies.clear();
        nextId = 1;
    }
}

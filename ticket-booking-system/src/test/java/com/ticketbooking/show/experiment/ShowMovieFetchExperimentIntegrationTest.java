package com.ticketbooking.show.experiment;

import com.ticketbooking.AbstractIntegrationTest;
import com.ticketbooking.movie.entity.Movie;
import com.ticketbooking.movie.repository.MovieRepository;
import com.ticketbooking.show.dto.ShowMovieSummaryDto;
import com.ticketbooking.show.entity.Show;
import com.ticketbooking.show.repository.ShowRepository;
import com.ticketbooking.theatre.entity.Screen;
import com.ticketbooking.theatre.entity.ScreenType;
import com.ticketbooking.theatre.entity.Theatre;
import com.ticketbooking.theatre.repository.ScreenRepository;
import com.ticketbooking.theatre.repository.TheatreRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;
import org.hibernate.LazyInitializationException;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@TestPropertySource(properties = {
        "spring.jpa.show-sql=true",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.format_sql=false",
        "logging.level.org.hibernate.SQL=DEBUG",
        "logging.level.org.hibernate.stat=INFO"
})
@DisplayName("Task 28: 100 Shows x Movies Fetch Strategy Experiment (N+1 vs JOIN FETCH vs EntityGraph vs DTO)")
class ShowMovieFetchExperimentIntegrationTest extends AbstractIntegrationTest {

    private static final int TOTAL_SHOWS = 100;

    @Autowired private MovieRepository movieRepository;
    @Autowired private TheatreRepository theatreRepository;
    @Autowired private ScreenRepository screenRepository;
    @Autowired private ShowRepository showRepository;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    private record ExperimentMetrics(
            String strategy,
            long sqlQueries,
            long entityFetches,
            long entityLoads,
            int managedInSession,
            double elapsedMs,
            long heapDeltaKb
    ) {}

    @BeforeEach
    void seedOneHundredShowsWithDistinctMovies() {
        Theatre theatre = theatreRepository.save(Theatre.builder()
                .name("Experiment Cineplex " + UUID.randomUUID())
                .city("Bengaluru")
                .address("MG Road")
                .build());
        Screen screen = screenRepository.save(Screen.builder()
                .name("Audi 1")
                .theatre(theatre)
                .totalSeats(200)
                .screenType(ScreenType.IMAX)
                .build());

        // Seed 100 distinct movies (each with ~1 KB CLOB description so entity vs DTO memory delta is realistic)
        String largeDescription = "A".repeat(1024);
        List<Movie> movies = new ArrayList<>(TOTAL_SHOWS);
        for (int i = 1; i <= TOTAL_SHOWS; i++) {
            movies.add(Movie.builder()
                    .title("Experiment Movie #" + i)
                    .description(largeDescription)
                    .durationMinutes(120 + (i % 45))
                    .language("English")
                    .genre("Sci-Fi")
                    .rating("PG-13")
                    .releaseDate(LocalDate.of(2025, 1, 1).plusDays(i))
                    .posterUrl("https://cdn.example.com/posters/movie-" + i + ".jpg")
                    .isActive(true)
                    .build());
        }
        movies = movieRepository.saveAllAndFlush(movies);

        Instant baseTime = Instant.now().plus(1, ChronoUnit.DAYS);
        List<Show> shows = new ArrayList<>(TOTAL_SHOWS);
        for (int i = 0; i < TOTAL_SHOWS; i++) {
            Instant start = baseTime.plus(i * 3L, ChronoUnit.HOURS);
            shows.add(Show.builder()
                    .movie(movies.get(i))
                    .screen(screen)
                    .showTime(start)
                    .endTime(start.plus(2, ChronoUnit.HOURS))
                    .basePrice(BigDecimal.valueOf(250 + (i % 5) * 50L))
                    .availableSeats(200)
                    .build());
        }
        showRepository.saveAllAndFlush(shows);
    }

    @Test
    @DisplayName("1. Compares SQL count, elapsed time, managed entities & heap across Lazy N+1, JOIN FETCH, EntityGraph, and DTO")
    void shouldMeasureAndCompareAllFourFetchStrategiesForHundredShows() throws Exception {
        SessionFactory sessionFactory = entityManagerFactory.unwrap(SessionFactory.class);
        Statistics stats = sessionFactory.getStatistics();
        stats.setStatisticsEnabled(true);

        // Warmup JIT & JDBC prepared statement caches (excluded from measured table)
        executeInReadOnlyTx(() -> {
            assertThat(showRepository.findAllShowMovieSummaries()).hasSize(TOTAL_SHOWS);
            return null;
        });

        // 1. Lazy Loading (N+1 problem)
        ExperimentMetrics lazyMetrics = runMeasuredExperiment("1. Lazy Loading (N+1)", sessionFactory, stats, () -> {
            List<Show> shows = showRepository.findAllOrderedForLazyExperiment();
            List<String> titles = new ArrayList<>(shows.size());
            for (Show s : shows) {
                titles.add(s.getMovie().getTitle()); // triggers 100 individual SELECTs on movies
            }
            assertThat(titles).hasSize(TOTAL_SHOWS);
            return shows;
        });

        // 2. JPQL JOIN FETCH
        ExperimentMetrics joinFetchMetrics = runMeasuredExperiment("2. JOIN FETCH", sessionFactory, stats, () -> {
            List<Show> shows = showRepository.findAllWithMovieJoinFetch();
            List<String> titles = new ArrayList<>(shows.size());
            for (Show s : shows) {
                titles.add(s.getMovie().getTitle());
            }
            assertThat(titles).hasSize(TOTAL_SHOWS);
            return shows;
        });

        // 3. @EntityGraph(attributePaths = {"movie"})
        ExperimentMetrics entityGraphMetrics = runMeasuredExperiment("3. @EntityGraph", sessionFactory, stats, () -> {
            List<Show> shows = showRepository.findAllWithMovieEntityGraph();
            List<String> titles = new ArrayList<>(shows.size());
            for (Show s : shows) {
                titles.add(s.getMovie().getTitle());
            }
            assertThat(titles).hasSize(TOTAL_SHOWS);
            return shows;
        });

        // 4. DTO Constructor Projection
        ExperimentMetrics dtoMetrics = runMeasuredExperiment("4. DTO Projection", sessionFactory, stats, () -> {
            List<ShowMovieSummaryDto> summaries = showRepository.findAllShowMovieSummaries();
            List<String> titles = new ArrayList<>(summaries.size());
            for (ShowMovieSummaryDto dto : summaries) {
                titles.add(dto.movieTitle());
            }
            assertThat(titles).hasSize(TOTAL_SHOWS);
            return summaries;
        });

        List<ExperimentMetrics> allResults = List.of(lazyMetrics, joinFetchMetrics, entityGraphMetrics, dtoMetrics);
        printComparisonTable(allResults);

        // Assert exact Hibernate Statistics invariants (N+1 causes >= 101 prepared statements and 100 entity fetches)
        assertThat(lazyMetrics.sqlQueries()).isGreaterThanOrEqualTo(TOTAL_SHOWS + 1L);
        assertThat(lazyMetrics.entityFetches()).isEqualTo(TOTAL_SHOWS);
        assertThat(lazyMetrics.managedInSession()).isEqualTo(TOTAL_SHOWS * 2);

        assertThat(joinFetchMetrics.sqlQueries()).isEqualTo(1L);
        assertThat(joinFetchMetrics.entityFetches()).isZero();
        assertThat(joinFetchMetrics.managedInSession()).isEqualTo(TOTAL_SHOWS * 2);

        assertThat(entityGraphMetrics.sqlQueries()).isEqualTo(1L);
        assertThat(entityGraphMetrics.entityFetches()).isZero();
        assertThat(entityGraphMetrics.managedInSession()).isEqualTo(TOTAL_SHOWS * 2);

        assertThat(dtoMetrics.sqlQueries()).isEqualTo(1L);
        assertThat(dtoMetrics.entityFetches()).isZero();
        assertThat(dtoMetrics.entityLoads()).isZero();
        assertThat(dtoMetrics.managedInSession()).isZero();
    }

    @Test
    @DisplayName("2. Accessing uninitialized @ManyToOne(LAZY) ByteBuddy proxy outside Hibernate Session throws LazyInitializationException")
    void shouldThrowLazyInitializationExceptionOutsideSessionBoundary() {
        List<Show> detachedShows = executeInReadOnlyTx(showRepository::findAllOrderedForLazyExperiment);
        assertThat(detachedShows).hasSize(TOTAL_SHOWS);

        // Transaction / Hibernate Session is now closed -> accessing movie.getTitle() on the proxy fails
        Show detached = detachedShows.get(0);
        assertThatThrownBy(() -> detached.getMovie().getTitle())
                .isInstanceOf(LazyInitializationException.class);
    }

    private ExperimentMetrics runMeasuredExperiment(
            String name,
            SessionFactory sessionFactory,
            Statistics stats,
            java.util.function.Supplier<Object> work
    ) throws Exception {
        sessionFactory.getCache().evictAllRegions();
        stats.clear();

        System.gc();
        Thread.sleep(40);
        long heapBefore = usedHeapBytes();

        record TxOutput(Object retainedResult, int managedInSession, long elapsedNanos) {}

        TxOutput output = executeInReadOnlyTx(() -> {
            entityManager.clear();
            long start = System.nanoTime();
            Object retained = work.get();
            long elapsedNanos = System.nanoTime() - start;
            int managedCount = entityManager.unwrap(Session.class).getStatistics().getEntityCount();
            return new TxOutput(retained, managedCount, elapsedNanos);
        });

        long heapAfter = usedHeapBytes();
        // Keep reference alive across heapAfter measurement so retained objects are included
        assertThat(output.retainedResult()).isNotNull();

        long deltaKb = Math.max(0L, (heapAfter - heapBefore) / 1024L);
        return new ExperimentMetrics(
                name,
                stats.getPrepareStatementCount(),
                stats.getEntityFetchCount(),
                stats.getEntityLoadCount(),
                output.managedInSession(),
                output.elapsedNanos() / 1_000_000.0,
                deltaKb
        );
    }

    private <T> T executeInReadOnlyTx(java.util.function.Supplier<T> supplier) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(status -> supplier.get());
    }

    private long usedHeapBytes() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    private void printComparisonTable(List<ExperimentMetrics> rows) {
        System.out.println("\n================ [TASK28-RESULTS: 100 Shows x 100 Distinct Movies] ================");
        System.out.printf("%-24s | %11s | %13s | %16s | %11s | %12s%n",
                "Strategy", "SQL Queries", "EntityFetches", "ManagedEntities", "Elapsed(ms)", "HeapDelta(KB)");
        System.out.println("---------------------------------------------------------------------------------------------------");
        for (ExperimentMetrics m : rows) {
            System.out.printf("%-24s | %11d | %13d | %16d | %11.2f | %12d%n",
                    m.strategy(), m.sqlQueries(), m.entityFetches(), m.managedInSession(), m.elapsedMs(), m.heapDeltaKb());
        }
        System.out.println("===================================================================================================\n");
    }
}

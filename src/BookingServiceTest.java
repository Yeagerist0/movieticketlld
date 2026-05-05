import enums.SeatType;
import exceptions.SeatNotAvailableException;
import models.*;
import services.*;
import strategies.StandardPricingStrategy;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class BookingServiceTest {
    public static void main(String[] args) throws InterruptedException {
        SeatLockService locks = SeatLockService.create();
        PaymentService payments = PaymentService.create();
        TheatreService theatres = TheatreService.create();
        BookingService bookings = BookingService.create(locks, payments, StandardPricingStrategy.create());
        ShowService shows = ShowService.create(bookings);
        MovieService movies = MovieService.create(theatres);

        City delhi = City.create("Delhi");
        Theatre pvr = theatres.addTheatre("PVR", delhi, "Center");
        List<Seat> seats = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            seats.add(Seat.create("A", i, SeatType.SILVER));
        }
        Screen screen = Screen.create("Audi 1", pvr, seats);
        pvr.addScreen(screen);
        Movie movie = movies.addMovie("TestFilm", "Drama", 120, "English");
        Show show = shows.addShow(movie, screen, LocalDateTime.of(2026, 5, 5, 19, 0));

        User alice = User.create("Alice", "alice@example.com", "9999999999");
        User bob = User.create("Bob", "bob@example.com", "8888888888");

        // Reject empty and duplicate seat requests
        boolean threwEmpty = false;
        try {
            bookings.bookTickets(show.getId(), List.of(), alice);
        } catch (IllegalArgumentException expected) {
            threwEmpty = true;
        }
        assert threwEmpty : "Expected IllegalArgumentException on empty seat list";

        boolean threwDup = false;
        try {
            bookings.bookTickets(show.getId(), List.of(seats.get(0).getId(), seats.get(0).getId()), alice);
        } catch (IllegalArgumentException expected) {
            threwDup = true;
        }
        assert threwDup : "Expected IllegalArgumentException on duplicate seatIds";

        // Concurrent booking race: only one thread may win seat A1
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        String targetSeat = seats.get(0).getId();

        for (User u : List.of(alice, bob)) {
            pool.submit(() -> {
                try {
                    ready.await();
                    bookings.bookTickets(show.getId(), List.of(targetSeat), u);
                    wins.incrementAndGet();
                } catch (SeatNotAvailableException e) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        ready.countDown();
        done.await();
        pool.shutdown();

        assert wins.get() == 1 : "Expected exactly 1 winner, got " + wins.get();
        assert conflicts.get() == 1 : "Expected exactly 1 conflict, got " + conflicts.get();

        System.out.println("BookingServiceTest passed.");
    }
}

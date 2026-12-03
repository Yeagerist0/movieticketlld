import enums.BookingStatus;
import enums.SeatType;
import exceptions.InvalidCancellationException;
import exceptions.SeatNotAvailableException;
import models.*;
import services.*;
import strategies.DynamicPricingStrategy;
import strategies.PromoPricingStrategy;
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

        // Payment bounds checks
        boolean threwPay = false;
        try {
            payments.processPayment("b1", 0);
        } catch (IllegalArgumentException expected) {
            threwPay = true;
        }
        assert threwPay : "Expected IllegalArgumentException for zero payment";

        // Dynamic pricing weekend evening multiplier (1.5x)
        Show satEvening = shows.addShow(movie, screen, LocalDateTime.of(2026, 5, 9, 20, 0));
        double dynamicPrice = DynamicPricingStrategy.create().calculateTotal(satEvening, List.of(seats.get(1)));
        assert dynamicPrice == 225.0 : "Expected 150 * 1.5 = 225.0, got " + dynamicPrice;

        // Cancellation releases seats and rejects double cancellation
        Booking b2 = bookings.bookTickets(satEvening.getId(), List.of(seats.get(1).getId()), bob).getBooking();
        CancellationService canceller = CancellationService.create(bookings, payments);
        canceller.cancelBooking(b2.getId());
        assert b2.getStatus() == BookingStatus.CANCELLED;

        boolean threwDoubleCancel = false;
        try {
            canceller.cancelBooking(b2.getId());
        } catch (InvalidCancellationException expected) {
            threwDoubleCancel = true;
        }
        assert threwDoubleCancel : "Double cancellation must be rejected";

        // Standard pricing handles empty lists cleanly
        assert StandardPricingStrategy.create().calculateTotal(satEvening, List.of()) == 0.0;

        // ShowService guards null scheduling params
        boolean threwBadShow = false;
        try {
            shows.addShow(null, screen, LocalDateTime.now());
        } catch (IllegalArgumentException expected) {
            threwBadShow = true;
        }
        assert threwBadShow : "Expected IllegalArgumentException for null movie";

        double promo = PromoPricingStrategy.of(DynamicPricingStrategy.create(), 20.0).calculateTotal(satEvening, List.of(seats.get(1)));
        assert promo == 180.0 : "Expected 20% off 225 = 180, got " + promo;
        boolean threwPromo = false;
        try { PromoPricingStrategy.of(StandardPricingStrategy.create(), 95.0); } catch (IllegalArgumentException e) { threwPromo = true; }
        assert threwPromo : "Expected IllegalArgumentException for >90% discount";

        assert bookings.getBookingsForUser(alice.getId()).size() + bookings.getBookingsForUser(bob.getId()).size() == 2;
        assert bookings.getAvailableSeatCount(show.getId()) == 3;
        assert bookings.getConfirmedRevenue(show.getId()) == 150.0;
        assert bookings.getConfirmedRevenue(satEvening.getId()) == 0.0;

        boolean threwNullUser = false;
        try { bookings.bookTickets(show.getId(), List.of(seats.get(2).getId()), null); } catch (IllegalArgumentException e) { threwNullUser = true; }
        assert threwNullUser : "Expected IllegalArgumentException for null user";

        boolean threwMovie = false;
        try { movies.addMovie(" ", "Drama", 90, "En"); } catch (IllegalArgumentException e) { threwMovie = true; }
        assert threwMovie : "Expected IllegalArgumentException for blank movie title";
        boolean threwTheatre = false;
        try { theatres.addTheatre("Cinema", null, "Addr"); } catch (IllegalArgumentException e) { threwTheatre = true; }
        assert threwTheatre : "Expected IllegalArgumentException for null city";

        boolean threwEmail = false;
        try { User.create("Bad", "not-an-email", "123"); } catch (IllegalArgumentException e) { threwEmail = true; }
        assert threwEmail : "Expected IllegalArgumentException for bad email";
        boolean threwUnmod = false;
        try { bookings.getAllBookings().clear(); } catch (UnsupportedOperationException e) { threwUnmod = true; }
        assert threwUnmod : "getAllBookings must be unmodifiable";

        assert locks.lockSeat("s9", "A1", "u1");
        assert locks.countActiveLocks("s9") == 1;
        locks.releaseLocks(null, null);
        locks.releaseLocks("s9", List.of("A1"));
        assert locks.countActiveLocks("s9") == 0;

        boolean threwScreen = false;
        try { Screen.create("Audi 2", pvr, List.of()); } catch (IllegalArgumentException e) { threwScreen = true; }
        assert threwScreen : "Expected IllegalArgumentException for empty screen seats";

        boolean threwBlankCancel = false;
        try { canceller.cancelBooking("  "); } catch (IllegalArgumentException e) { threwBlankCancel = true; }
        assert threwBlankCancel : "Expected IllegalArgumentException for blank bookingId";

        locks.shutdown();
        System.out.println("BookingServiceTest passed.");
    }
}

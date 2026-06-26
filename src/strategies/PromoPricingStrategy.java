package strategies;

import models.Seat;
import models.Show;
import java.util.List;
import java.util.Objects;

public class PromoPricingStrategy implements PricingStrategy {
    private final PricingStrategy delegate;
    private final double discountPercent;

    private PromoPricingStrategy(PricingStrategy delegate, double discountPercent) {
        this.delegate = Objects.requireNonNull(delegate, "delegate strategy required");
        if (discountPercent < 0.0 || discountPercent > 90.0) {
            throw new IllegalArgumentException("discountPercent must be in [0, 90]");
        }
        this.discountPercent = discountPercent;
    }

    public static PromoPricingStrategy of(PricingStrategy delegate, double discountPercent) {
        return new PromoPricingStrategy(delegate, discountPercent);
    }

    @Override
    public double calculateTotal(Show show, List<Seat> seats) {
        double base = delegate.calculateTotal(show, seats);
        return Math.round(base * (1.0 - discountPercent / 100.0) * 100.0) / 100.0;
    }
}

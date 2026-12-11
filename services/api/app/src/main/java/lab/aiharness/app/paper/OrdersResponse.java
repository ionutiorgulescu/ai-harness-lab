package lab.aiharness.app.paper;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** {@code GET /portfolio/orders}'s body: the latest orders, newest first. Amounts in cents. */
record OrdersResponse(List<OrderView> orders) {

    /** One filled order, and the run whose call placed it (and that a person approved). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrderView(
            long id,
            String symbol,
            String side,
            int quantity,
            BigDecimal price,
            BigDecimal total,
            Instant placedAt,
            @Nullable String runId) {}

    static OrdersResponse of(List<PaperAccount.Order> orders) {
        return new OrdersResponse(orders.stream()
                .map(order -> new OrderView(
                        order.id(),
                        order.symbol(),
                        order.side().wire(),
                        order.quantity(),
                        PortfolioResponse.cents(order.price()),
                        PortfolioResponse.cents(order.total()),
                        order.placedAt(),
                        order.runId()))
                .toList());
    }
}

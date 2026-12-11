package lab.aiharness.app.paper;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /portfolio}: the paper account as it stands, for the console, and
 * {@code GET /portfolio/orders}: its latest orders. Only the agent's tools change it, and every
 * order among them waits for a person.
 */
@RestController
class PortfolioController {

    private final PaperAccount account;

    PortfolioController(PaperAccount account) {
        this.account = account;
    }

    /** How many orders the history shows: the latest. */
    static final int ORDERS = 50;

    @GetMapping("/portfolio")
    PortfolioResponse portfolio() {
        return PortfolioResponse.of(account.portfolio());
    }

    /** The latest {@value #ORDERS} orders, newest first, each with the run that placed it. */
    @GetMapping("/portfolio/orders")
    OrdersResponse orders() {
        return OrdersResponse.of(account.orders(ORDERS));
    }
}

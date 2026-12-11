package lab.aiharness.app.paper;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /portfolio}: the paper account as it stands, for the console. Only the agent's tools
 * change it, and every order among them waits for a person.
 */
@RestController
class PortfolioController {

    private final PaperAccount account;

    PortfolioController(PaperAccount account) {
        this.account = account;
    }

    @GetMapping("/portfolio")
    PortfolioResponse portfolio() {
        return PortfolioResponse.of(account.portfolio());
    }
}

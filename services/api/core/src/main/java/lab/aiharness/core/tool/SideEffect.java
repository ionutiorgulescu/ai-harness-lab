package lab.aiharness.core.tool;

/**
 * What a tool changes in the world, declared by the tool itself. The policy decides from it:
 * a tool that changes nothing is always allowed; the others go through its rules.
 */
public enum SideEffect {
    /** Reads only (market data, the read-only sandbox). */
    NONE,
    /** Changes our own records, e.g. a watchlist. */
    WRITE,
    /** Moves money, even paper money: an order. */
    MONEY
}

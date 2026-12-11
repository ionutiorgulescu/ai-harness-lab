// Generated from contracts/api.openapi.yaml by `pnpm web:types`. Do not edit.

export interface paths {
    "/runs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * List runs, newest first
         * @description A page of runs, newest first, each as a short summary; hidden runs are left out. To read on, send the page's
         *     `next` back as `cursor`. A cursor continues after the last run you saw, so runs asked
         *     in the meantime don't shift the pages: nothing is shown twice or skipped.
         */
        get: operations["listRuns"];
        put?: never;
        /**
         * Ask a question
         * @description Queues a run and answers at once with `202`, the run and its URL. With an
         *     `Idempotency-Key`, sending the same request again returns the run it started (with
         *     `Idempotent-Replayed: true`) instead of starting another.
         */
        post: operations["askQuestion"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        /** Read a run as it stands */
        get: operations["getRun"];
        put?: never;
        post?: never;
        /**
         * Take a finished run off the list
         * @description Hides a finished run: the runs list no longer shows it. Nothing is deleted: its events
         *     stay on record, and the run can still be read by its id, with `hiddenAt`. Hiding a hidden
         *     run again changes nothing. A run still going must be cancelled first.
         */
        delete: operations["hideRun"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Cancel a run
         * @description Stops a run that hasn't finished. A late reply from the model is thrown away.
         */
        post: operations["cancelRun"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}/approval": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Approve or deny the tool call a paused run waits on
         * @description A run whose status is `awaiting_approval` waits for a person to decide on one tool call
         *     (`pendingApproval`). The decision queues the run again: an approved call then runs (the
         *     policy's hard limits still apply); a denied one doesn't, and the model reads the note.
         */
        post: operations["decideApproval"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}/events": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        /** List what happened in a run, in order */
        get: operations["listRunEvents"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}/events/stream": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        /**
         * Receive a run's events as they happen
         * @description Server-Sent Events. Each message's `data` is one `RunEvent` as JSON, the same as an
         *     item of `GET /runs/{id}/events`; its `id` is the event's `seq` and its `event` the
         *     event's `type`. A client that reconnects sends `Last-Event-ID` and gets only what came
         *     after it; browsers' `EventSource` does this on its own. The stream closes after
         *     `run.finished`, `run.cancelled` or `run.failed`.
         */
        get: operations["streamRunEvents"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/runs/{id}/sources": {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        /**
         * The outside sources a run read
         * @description The news articles the run's `get_news` calls returned, in order. The model only saw each
         *     article's id: the title, publisher and link here come from the database, so no link can
         *     have been written by the model or by a headline. Only `https` links are listed.
         */
        get: operations["getRunSources"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/market/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * How recent the market data is
         * @description Live, a ticker is fetched from Yahoo Finance the first time it is asked about, and again
         *     once its data is older than 12 hours; offline, only the stored data is used (ADR 0020).
         */
        get: operations["getMarketStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/market/refresh": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * Fetch every ticker again, in the background
         * @description One ticker at a time, with a pause between them. A ticker that fails keeps its data.
         *     Follow it with `GET /market/status`.
         */
        post: operations["refreshMarketData"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/market/prices": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * A ticker's daily closes over a period
         * @description For the console's charts, which ask for the periods the agent's own tool calls used.
         *     Oldest first; empty if the period has no trading days.
         */
        get: operations["getPrices"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/portfolio": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * Read the paper account
         * @description Cash, the shares held and the watchlist. Values use the market-data snapshot's latest
         *     prices; amounts are rounded to cents. Only the agent's tools change the account, and every
         *     order waits for a person to approve it.
         */
        get: operations["getPortfolio"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/portfolio/orders": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * The paper account's latest orders
         * @description The latest 50 orders, newest first. Each names the run whose call placed it, so its
         *     conversation and approval are one click away.
         */
        get: operations["listOrders"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AskRequest: {
            /**
             * @description The question, in plain words. Spaces around it are removed.
             * @example What was KO's maximum drawdown in 2022, and how volatile was it?
             */
            question: string;
        };
        /**
         * @description `queued → running → answered | stopped | failed | cancelled`. The last four are final.
         *     `awaiting_approval`: paused until a person decides on a tool call; then `queued` again.
         *     `stopped` means the run ended on a limit or a model failure (see `stopReason`);
         *     `failed` means a bug ended it.
         * @enum {string}
         */
        RunStatus: "queued" | "running" | "awaiting_approval" | "answered" | "stopped" | "failed" | "cancelled";
        Run: {
            /** Format: uuid */
            id: string;
            question: string;
            status: components["schemas"]["RunStatus"];
            /**
             * @description Present once the agent has finished.
             * @enum {string}
             */
            outcome?: "answered" | "stopped";
            /** @description The final answer (Markdown), when `outcome` is `answered`. */
            answer?: string;
            stopReason?: components["schemas"]["StopReason"];
            /** @description More about why the run stopped, when there is more to say. */
            detail?: string;
            /** @description Every model call so far, with the tool calls it asked for. */
            steps: components["schemas"]["Step"][];
            usage: components["schemas"]["Usage"];
            /** Format: date-time */
            createdAt: string;
            pendingApproval?: components["schemas"]["PendingApproval"];
            /**
             * Format: date-time
             * @description When the run was taken off the runs list. Absent while it is listed.
             */
            hiddenAt?: string;
        };
        RunSources: {
            articles: components["schemas"]["SourceArticle"][];
        };
        /** @description A news article the run read, as the database has it. */
        SourceArticle: {
            /** @description The `get_news` call that returned it. */
            callId: string;
            symbol: string;
            /** @description Cleaned to one line of visible text, at most 300 characters. */
            title: string;
            publisher: string;
            /** Format: date-time */
            publishedAt: string;
            /** Format: uri */
            url: string;
            /**
             * @description The link's host, shown next to it so a reader sees where it goes.
             * @example www.fool.com
             */
            domain: string;
        };
        MarketStatus: {
            /** @description Whether missing and stale tickers are fetched from Yahoo Finance. */
            live: boolean;
            tickers: number;
            /**
             * Format: date
             * @description The last trading day in the data. Absent before any import.
             */
            asOf?: string;
            /**
             * Format: date-time
             * @description When a ticker was last fetched.
             */
            fetchedAt?: string;
            refresh?: components["schemas"]["Refresh"];
        };
        /** @description A refresh of every ticker, running or finished. Kept in memory until a restart. */
        Refresh: {
            running: boolean;
            done: number;
            total: number;
            /** @description Tickers that couldn't be fetched; they keep their data. */
            failed: string[];
            /** Format: date-time */
            startedAt: string;
            /** Format: date-time */
            finishedAt?: string;
        };
        PriceSeries: {
            symbol: string;
            prices: components["schemas"]["PricePoint"][];
        };
        PricePoint: {
            /** Format: date */
            date: string;
            close: number;
            /** @description The close adjusted for splits and dividends; total return follows it. */
            adjClose: number;
        };
        /** @description The tool call a paused run waits on. Present while the status is `awaiting_approval`. */
        PendingApproval: {
            callId: string;
            tool: string;
            /** @description The call's arguments, as the model wrote them. */
            arguments: {
                [key: string]: unknown;
            };
            rule: components["schemas"]["PolicyRule"];
            /** @description Why the policy asks a person, in words. */
            reason: string;
            /** Format: date-time */
            requestedAt: string;
        };
        ApprovalRequest: {
            /** @enum {string} */
            decision: "approve" | "deny";
            /** @description Optional. When the call is denied, the model reads it. */
            note?: string;
        };
        RunPage: {
            items: components["schemas"]["RunSummary"][];
            /** @description The cursor for the next page; absent on the last page. Opaque. */
            next?: string;
        };
        /** @description A run in a list; read the run itself for its steps and answer. */
        RunSummary: {
            /** Format: uuid */
            id: string;
            question: string;
            status: components["schemas"]["RunStatus"];
            /** @description Model calls so far. */
            steps: number;
            /** @description Prompt and completion tokens so far. */
            tokens: number;
            /** Format: date-time */
            createdAt: string;
            /**
             * Format: date-time
             * @description Present once the run has ended.
             */
            finishedAt?: string;
        };
        Portfolio: {
            /** @description What the account opened with. */
            startingCash: number;
            /** @description What is left to buy with. */
            cash: number;
            /** @description What the positions are worth; one with no price counts at its cost. */
            positionsValue: number;
            /** @description Cash plus positions. */
            totalValue: number;
            /** @description Gained or lost since the account opened, sales included. */
            profitLoss: number;
            positions: components["schemas"]["Position"][];
            watchlist: components["schemas"]["WatchlistEntry"][];
        };
        /** @description Shares held in one ticker. Price, value and profit are left out if the data has no price for it now. */
        Position: {
            /** @example KO */
            symbol: string;
            shares: number;
            /** @description What each share held cost, on average; a sale doesn't change it. */
            averageCost: number;
            /** @description The snapshot's latest price. */
            price?: number;
            value?: number;
            /** @description Not yet realised, at the latest price. */
            profitLoss?: number;
        };
        WatchlistEntry: {
            symbol: string;
            reason: string;
            /** Format: date-time */
            addedAt: string;
            /**
             * Format: uuid
             * @description The run that added it, or last changed its reason.
             */
            runId?: string;
        };
        Orders: {
            orders: components["schemas"]["Order"][];
        };
        /** @description A filled paper order. Amounts are rounded to cents. */
        Order: {
            /** Format: int64 */
            id: number;
            symbol: string;
            /** @enum {string} */
            side: "buy" | "sell";
            quantity: number;
            price: number;
            total: number;
            /** Format: date-time */
            placedAt: string;
            /**
             * Format: uuid
             * @description The run whose call placed it, after a person approved it.
             */
            runId?: string;
        };
        /** @enum {string} */
        StopReason: "MAX_STEPS" | "TOKEN_BUDGET" | "TIMEOUT" | "REPEATED_CALL" | "TRUNCATED" | "NO_ANSWER" | "MODEL_FAILED";
        /** @enum {string} */
        FinishReason: "STOP" | "TOOL_CALLS" | "LENGTH";
        /**
         * @description `DENIED`: the policy refused the call before it ran; `rule` says which check.
         * @enum {string}
         */
        ToolStatus: "SUCCEEDED" | "FAILED" | "INVALID_ARGUMENTS" | "UNKNOWN_TOOL" | "CRASHED" | "DENIED";
        /**
         * @description The policy check that refused a call, or asked a person to approve it, for the audit.
         *     `person`: someone denied the call. `order-size`: a paper order over the size limit.
         *     `money-needs-approval`: the call moves (paper) money. `untrusted-input`: the run read
         *     untrusted text (news) before this change.
         * @example write-budget
         */
        PolicyRule: string;
        Step: {
            number: number;
            model: string;
            /** @description What the model wrote (empty when it only called tools). */
            content: string;
            /** @description The model's reasoning, for models that show it. */
            thinking?: string;
            finishReason: components["schemas"]["FinishReason"];
            toolCalls: components["schemas"]["ToolCall"][];
            usage: components["schemas"]["Usage"];
        };
        ToolCall: {
            id: string;
            tool: string;
            /** @description The arguments as the model sent them (raw text when they weren't valid JSON). */
            arguments?: unknown;
            status: components["schemas"]["ToolStatus"];
            /** @description What the model was told the tool returned. */
            observation: string;
            elapsedMs: number;
            rule?: components["schemas"]["PolicyRule"];
        };
        Usage: {
            promptTokens: number;
            completionTokens: number;
        };
        RunEventList: components["schemas"]["RunEvent"][];
        /** @description One thing that happened in a run. `type` says which, and the shape of `data`. */
        RunEvent: components["schemas"]["RunCreatedEvent"] | components["schemas"]["ModelStartedEvent"] | components["schemas"]["ModelRepliedEvent"] | components["schemas"]["ToolStartedEvent"] | components["schemas"]["ToolFinishedEvent"] | components["schemas"]["ApprovalRequestedEvent"] | components["schemas"]["ApprovalDecidedEvent"] | components["schemas"]["RunFinishedEvent"] | components["schemas"]["RunCancelledEvent"] | components["schemas"]["RunFailedEvent"];
        EventBase: {
            /** @description The event's place in the run, from 1. Also its SSE `id`. */
            seq: number;
            type: string;
            /** Format: date-time */
            createdAt: string;
        };
        RunCreatedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "run.created";
            data: components["schemas"]["RunCreatedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "run.created";
        };
        ModelStartedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "model.started";
            data: components["schemas"]["ModelStartedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "model.started";
        };
        ToolStartedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "tool.started";
            data: components["schemas"]["ToolStartedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "tool.started";
        };
        ModelRepliedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "model.replied";
            data: components["schemas"]["ModelRepliedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "model.replied";
        };
        ToolFinishedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "tool.finished";
            data: components["schemas"]["ToolFinishedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "tool.finished";
        };
        ApprovalRequestedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "approval.requested";
            data: components["schemas"]["ApprovalRequestedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "approval.requested";
        };
        ApprovalDecidedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "approval.decided";
            data: components["schemas"]["ApprovalDecidedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "approval.decided";
        };
        RunFinishedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "run.finished";
            data: components["schemas"]["RunFinishedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "run.finished";
        };
        RunCancelledEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "run.cancelled";
            data: Record<string, never>;
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "run.cancelled";
        };
        RunFailedEvent: components["schemas"]["EventBase"] & {
            /** @constant */
            type: "run.failed";
            data: components["schemas"]["RunFailedData"];
        } & {
            /**
             * @description discriminator enum property added by openapi-typescript
             * @enum {string}
             */
            type: "run.failed";
        };
        RunCreatedData: {
            /**
             * @description The system prompt's id and version.
             * @example research-agent@v3
             */
            promptId: string;
            /** @description How many tools the agent was given. */
            tools: number;
        };
        /**
         * @description The worker that does the piece: `<process id>-<random>`. A different process id from the
         *     last piece's means another process took the run over (after a crash, say).
         * @example 97327-a1b2c3d4
         */
        Worker: string;
        /** @description Which try this is; above 1, an earlier try died or failed. */
        Attempt: number;
        /** @description A worker is about to call the model for this step. */
        ModelStartedData: {
            step: number;
            worker: components["schemas"]["Worker"];
            attempt: components["schemas"]["Attempt"];
        };
        /** @description A worker is about to run this tool call. */
        ToolStartedData: {
            step: number;
            callId: string;
            tool: string;
            worker: components["schemas"]["Worker"];
            attempt: components["schemas"]["Attempt"];
        };
        ModelRepliedData: {
            step: number;
            model: string;
            finishReason: components["schemas"]["FinishReason"];
            toolCalls: number;
            promptTokens: number;
            completionTokens: number;
            /** @description How long the call took, gateway and model together. */
            ms: number;
        };
        ToolFinishedData: {
            step: number;
            callId: string;
            tool: string;
            status: components["schemas"]["ToolStatus"];
            ms: number;
            rule?: components["schemas"]["PolicyRule"];
        };
        /** @description The run paused; the call waits for a person. */
        ApprovalRequestedData: {
            step: number;
            callId: string;
            tool: string;
            rule: components["schemas"]["PolicyRule"];
        };
        /** @description A person decided; the run is queued again. */
        ApprovalDecidedData: {
            callId: string;
            tool: string;
            /** @enum {string} */
            decision: "approve" | "deny";
        };
        RunFinishedData: {
            /** @enum {string} */
            status: "answered" | "stopped";
            steps: number;
            tokens: number;
            /** @description Time spent working on the run, not counting time in the queue. */
            activeMs: number;
            reason?: components["schemas"]["StopReason"];
        };
        RunFailedData: {
            reason: string;
            attempts: number;
        };
        /**
         * @description RFC 9457 problem details. Without `type`, the problem is `about:blank`: the HTTP status
         *     says it all, and `detail` says what happened this time.
         */
        Problem: {
            /** Format: uri-reference */
            type?: string;
            title: string;
            status: number;
            /** @description What went wrong this time. Never contains prompt text. */
            detail?: string;
            /** Format: uri-reference */
            instance?: string;
        };
    };
    responses: {
        /** @description The request doesn't match this contract (a blank question, a bad id, ...). */
        BadRequest: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                "application/problem+json": components["schemas"]["Problem"];
            };
        };
        /** @description No run has this id. */
        NotFound: {
            headers: {
                [name: string]: unknown;
            };
            content: {
                /**
                 * @example {
                 *       "title": "Not Found",
                 *       "status": 404,
                 *       "detail": "No run with id 58eca6cf-1f0e-4d2b-9a43-3f1f2b6f9d11"
                 *     }
                 */
                "application/problem+json": components["schemas"]["Problem"];
            };
        };
    };
    parameters: {
        /** @description The run's id. */
        RunId: string;
    };
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    listRuns: {
        parameters: {
            query?: {
                /** @description How many runs per page. */
                limit?: number;
                /** @description The `next` of the page before; leave it out for the first page. */
                cursor?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description A page of runs. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RunPage"];
                };
            };
            400: components["responses"]["BadRequest"];
        };
    };
    askQuestion: {
        parameters: {
            query?: never;
            header?: {
                /**
                 * @description Any string the client makes up for this question, sent again on retries.
                 * @example 2f0c0e1e-6a3e-4a7b-9c39-5d1d0e8b7a10
                 */
                "Idempotency-Key"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AskRequest"];
            };
        };
        responses: {
            /** @description The run is queued (or, for a replayed key, the run it started). */
            202: {
                headers: {
                    /** @description The run's URL. */
                    Location?: string;
                    /** @description `true` when the response is for a request already received. */
                    "Idempotent-Replayed"?: "true";
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Run"];
                };
            };
            400: components["responses"]["BadRequest"];
            /** @description The idempotency key was already used for a different question. */
            422: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    getRun: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The run. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Run"];
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
        };
    };
    hideRun: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The run is hidden. */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
            /** @description The run is still going (queued, running or waiting for approval). */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    cancelRun: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The cancelled run. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Run"];
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
            /** @description The run has already finished. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    decideApproval: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ApprovalRequest"];
            };
        };
        responses: {
            /** @description The run, queued again. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Run"];
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
            /** @description The run isn't waiting for a decision. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    listRunEvents: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The run's events, oldest first. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RunEventList"];
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
        };
    };
    streamRunEvents: {
        parameters: {
            query?: never;
            header?: {
                /** @description The `seq` of the last event the client received. */
                "Last-Event-ID"?: number;
            };
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The event stream. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    /**
                     * @example id: 1
                     *     event: run.created
                     *     data: {"seq":1,"type":"run.created","data":{"promptId":"research-agent@v3","tools":9},"createdAt":"2026-12-10T09:30:00.123Z"}
                     */
                    "text/event-stream": string;
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
        };
    };
    getRunSources: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description The run's id. */
                id: components["parameters"]["RunId"];
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The run's sources; empty if it read none. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RunSources"];
                };
            };
            400: components["responses"]["BadRequest"];
            404: components["responses"]["NotFound"];
        };
    };
    getMarketStatus: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The data's date, and the refresh running now or the last one. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["MarketStatus"];
                };
            };
        };
    };
    refreshMarketData: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Started. */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Refresh"];
                };
            };
            /** @description A refresh is already running, or the data is offline. */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    getPrices: {
        parameters: {
            query: {
                symbol: string;
                from: string;
                /** @description On or after `from`, at most ten years later. */
                to: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The days in the period. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["PriceSeries"];
                };
            };
            400: components["responses"]["BadRequest"];
            /** @description No ticker with this symbol. */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["Problem"];
                };
            };
        };
    };
    getPortfolio: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The account as it stands. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Portfolio"];
                };
            };
        };
    };
    listOrders: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description The orders. */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["Orders"];
                };
            };
        };
    };
}

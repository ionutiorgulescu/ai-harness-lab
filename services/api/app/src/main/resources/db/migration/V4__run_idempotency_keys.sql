-- Idempotency keys on POST /runs (block 4.1): a client that retries a request it isn't sure went
-- through sends the same key, and gets the run it already started instead of a second one. The
-- unique index settles two retries arriving at once: one insert wins, the other finds its run.

alter table runs
    add column idempotency_key text,
    add column request_hash    text, -- SHA-256 of what was asked: the same key must mean the same request
    add check ((idempotency_key is null) = (request_hash is null));

create unique index runs_by_idempotency_key on runs (idempotency_key) where idempotency_key is not null;

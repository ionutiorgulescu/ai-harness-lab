# 0017. A policy checked before every tool call

- **Status:** Accepted
- **Date:** 2026-12-10

## Context

Block 4.2 gives the agent tools that change things: a watchlist and paper orders. The model
decides which tools to call, and it reads untrusted text (news headlines) that may try to steer
it. A schema can say an argument is a string; it can't say "at most five changes per run" or
"only tickers we have". Something has to decide, for each call, whether it may run, and the
decision has to be on record.

## Decision

- **Each tool declares its side effect** on its spec: `NONE`, `WRITE` or `MONEY`. The model is
  not told; the policy is.
- **Core has a `Policy`**, plain Java like the loop: a list of rules. A call with no side effect
  is always allowed; any other goes through the rules in order, and the first that refuses it
  wins. Rules so far: a budget of changes per run (`write-budget`) and per-tool argument checks.
- **The loop asks the policy before running a call.** A refused call doesn't run. It is saved
  with status `DENIED` and the rule's name, its `tool.finished` event carries both, and the
  model gets `Not allowed: <reason>` as the tool's result, so it can change its plan. The run
  carries on.
- **The app builds the policy from settings** (`harness.policy.*`), so limits change without a
  code change.
- **The policy sees a neutral view of the call** (`ProposedCall`: tool, arguments, effect and
  the run's earlier calls), not the loop's state, so the two packages don't depend on each
  other.

A third decision, "needs approval", comes with block 4.2's approvals: it pauses the run, which
needs a status, an API and a place in the queue.

## Consequences

- No tool with a side effect can run without passing the rules, whatever the model was told.
- Every refusal is on record: which call, which rule, what the model was told.
- A refused call costs a model call (the model reads the refusal and replies), which is the
  point: it can recover instead of the run failing.
- Run states saved before this block have no `rule` on their tool calls; the codec reads them as
  none, so the saved format stays at version 1.

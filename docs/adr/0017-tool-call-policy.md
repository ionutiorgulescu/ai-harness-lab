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

### Approvals (4.2.2)

- **A third decision, `NeedsApproval`.** Rule `money-needs-approval` asks a person for every
  call that moves money (paper money). A refusal wins over a request for approval, and an
  approval doesn't lift a refusal: a person can't approve a call past a hard limit.
- **The run pauses in its state.** `RunState.approval` holds the waiting call (arguments, rule,
  reason, when). The step stays in progress with the call not yet handled, so nothing ran. The
  run's status is `awaiting_approval`, and it has no job in the queue: no worker touches it,
  for as long as it waits, through restarts.
- **`POST /runs/{id}/approval`** (`approve` or `deny`, with an optional note) records the
  decision in the state and queues the run again, in one transaction. The next piece runs an
  approved call, or saves a denied one as `DENIED` with rule `person`; the model reads the note.
  Deciding on a run that isn't waiting is a 409.
- **The record is the run itself:** the state and the events `approval.requested` and
  `approval.decided`. There is no separate approvals table.
- **Only work that starts is announced** (`AgentLoop.startsWorkNext`): no `tool.started` for a
  call that waits for a person, or that the policy or a person refuses. Its `tool.finished`
  (`DENIED`) is its only event.

### Untrusted input (4.2.5)

- **A tool declares whether its result is third-party text** (`ToolSpec.untrustedOutput`); only
  `get_news` does. The policy sees, for each earlier call, whether it ran and whether its result
  was untrusted.
- **Rule `untrusted-input`:** once a run has read untrusted text, every call that changes
  something waits for a person, even one that normally runs on its own. It comes before
  `money-needs-approval`, so its reason is the one shown. This is the "Agents Rule of Two":
  untrusted input and a change of state need a human in the loop. It holds whatever the model
  decided, so it doesn't depend on the model resisting the injection. See
  `docs/threat-model.md`.

## Consequences

- No tool with a side effect can run without passing the rules, whatever the model was told.
- Every refusal is on record: which call, which rule, what the model was told.
- A refused call costs a model call (the model reads the refusal and replies), which is the
  point: it can recover instead of the run failing.
- Run states saved before this block have no `rule` on their tool calls; the codec reads them as
  none, so the saved format stays at version 1.

"""Session-only routine lookup and gated replay. The client owns its local files."""

from __future__ import annotations

from ..brain.loop import RunResult
from ..clock import ActionTiming
from ..tasks.routines import Routine, RoutineError
from .dispatch import recoverable


def _key(name: str) -> str:
    return " ".join(name.split()).casefold()


MAX_ROUTINES = 32


def catalog(data: dict) -> dict[str, Routine]:
    rows = data.get("routines")
    if not isinstance(rows, list):
        raise RoutineError("routines: expected a list of named routines")
    if len(rows) > MAX_ROUTINES:
        raise RoutineError(f"routines: at most {MAX_ROUTINES} named routines (this set has {len(rows)})")
    result = {}
    first: dict[str, int] = {}
    for position, row in enumerate(rows, 1):
        where = f"routine {position}"
        if not isinstance(row, dict) or set(row) != {"name", "plan"}:
            raise RoutineError(f"{where}: expected exactly name and plan")
        name = row["name"]
        if not isinstance(name, str) or not name.isprintable() or not _key(name):
            raise RoutineError(f"{where}: the name must be printable text with at least one word")
        if len(name) > 80:
            raise RoutineError(f"{where}: the name is {len(name)} characters; at most 80")
        key = _key(name)
        if key in first:
            raise RoutineError(f"{where} ({name!r}): the name is already used by routine {first[key]}")
        first[key] = position
        result[key] = Routine.read(row["plan"], where=f"{where} ({name!r})")
    return result


_STOP_WORDS = {
    "a", "an", "and", "do", "for", "in", "it", "me", "my", "of", "on",
    "please", "the", "to", "with",
}


def _intent_words(text: str) -> set[str]:
    return {
        word.strip(".,!?;:()[]{}'\\\"")
        for word in _key(text).split()
        if word.strip(".,!?;:()[]{}'\\\"") and word.strip(".,!?;:()[]{}'\\\"") not in _STOP_WORDS
    }


def match(routines: dict[str, Routine], text: str, *, exact: bool = False) -> Routine | None:
    verb, _, name = _key(text).partition(" ")
    if verb != "run":
        return None
    # Speech transcription often adds a final period. Prefer the exact name.
    if exact or name in routines:
        return routines.get(name)
    exact_match = routines.get(name.removesuffix("."))
    if exact_match is not None:
        return exact_match

    # Bounded lexical intent match over the user-approved skill name and goal.
    # Explicit "run" is still required; ties and weak matches fall back to planning.
    query = _intent_words(name)
    if not query:
        return None
    ranked: list[tuple[float, Routine]] = []
    for key, routine in routines.items():
        target = _intent_words(key) | _intent_words(routine.request)
        if not target:
            continue
        overlap = len(query & target) / len(query)
        jaccard = len(query & target) / len(query | target)
        score = 0.8 * overlap + 0.2 * jaccard
        ranked.append((score, routine))
    ranked.sort(key=lambda item: item[0], reverse=True)
    if not ranked or ranked[0][0] < 0.72:
        return None
    if len(ranked) > 1 and ranked[0][0] - ranked[1][0] < 0.15:
        return None
    return ranked[0][1]


async def replay(brain, routine: Routine) -> RunResult | None:
    """None means the planner can take over. Never retry a possibly posted action.
    A replay posts input like a run, so it holds the acting lock (safety/acting.py)."""
    with brain.acting():
        result = await _replay(brain, routine)
    # Whatever path returned: once a stop or the kill switch is in force the
    # replay ends as stopped, never done, an error, or None (None hands off to
    # a new planner, with its own kill switch, that would act again).
    if _halted(brain.executor.s, brain) and (result is None or result.status != "stopped"):
        return RunResult("stopped")
    return result


def _halted(session, brain) -> bool:
    return session.guard_tripped() or session.stopping or brain.killswitch.stopped


def _stopped(session, brain) -> bool:
    """`_halted`, or an interrupt. Not read after a line the client refused:
    the dispatcher interrupts the run itself then (`command rejected`), and a
    stale target or a recoverable refusal still hands off to the planner."""
    return _halted(session, brain) or brain.interrupted.is_set()


async def _replay(brain, routine: Routine) -> RunResult | None:
    session = brain.executor.s
    brain.task = routine.request
    if not await brain.ring.wait_first():
        return RunResult("error", error="No screen frame for this routine")
    for index, step in enumerate(routine.steps, 1):
        if _stopped(session, brain):
            return RunResult("stopped")
        # Frames held by the app: the newest is from before the hold, so no
        # step resolves on it. Wait for a newer one, or stop and name the cause.
        why = await brain._wait_frames()
        if _stopped(session, brain):
            return RunResult("stopped")  # _wait_frames gives up on the kill switch too: a stop, not a hold
        if why is not None:
            return RunResult("error", error=f"the app stopped sending the screen: {why}")
        frame = brain.ring.newest()
        if not frame or not brain.elements or step.action == "plan":
            return None
        table = await brain.elements.wait_for(frame.seq, frame.width, frame.height)
        if _stopped(session, brain):
            return RunResult("stopped")
        frame = brain.ring.newest()
        if not table or not frame or table.frame_seq != frame.seq or not table.fits(frame.width, frame.height):
            return None
        # Check after obtaining the fresh table, immediately before resolving
        # the semantic target. Android captures the full display, so app
        # switches must invalidate the shortcut rather than reuse same labels.
        current_app = await brain.front_bundle()
        if current_app and current_app != routine.target:
            return None
        cmd = step.resolve(table, routine.request)
        if cmd is None:
            return None
        brain.table = table
        now = brain.clock.now()
        timing = ActionTiming(1, index, cmd.raw, frame.t, now, now, now, now)
        await brain._dispatch(cmd, timing, frame)
        error = timing.extra.get("error")
        if timing.extra.get("skipped"):
            # A stop or interrupt landed while the line waited for the gate or
            # the send: it was never sent, so the replay neither moves on nor
            # counts it as done.
            return RunResult("stopped")
        if brain.killswitch.stopped or timing.extra.get("verdict") not in ("allow", "confirm"):
            return RunResult("stopped", "routine action refused")
        if error and _halted(session, brain):
            return RunResult("stopped")
        if not error and _stopped(session, brain):
            return RunResult("stopped")  # sent, then stopped: no next step
        if error:
            # The ordinary dispatcher waits for a newer frame on stale_target.
            # Only explicit, unposted refusals can hand off to the planner.
            if error == "stale_target" or recoverable(error, session.mode):
                return None
            return RunResult("stopped", "routine action failed")
        if index < len(routine.steps) and not brain.cfg.dry_run:
            # A changed or unchanged table must correspond to a subsequent frame.
            if not await brain.ring.wait_for(lambda f, seq=frame.seq: f.seq > seq, brain.cfg.app_response_timeout_s):
                return RunResult("stopped") if _stopped(session, brain) else None
    if _stopped(session, brain):
        return RunResult("stopped")  # after the last step: never reported as done
    if brain.cfg.dry_run:
        result = RunResult("done", "Dry-run preview of saved skill", commands=len(routine.steps), timings=brain.timings)
    else:
        # The final input acknowledgement is not proof of the requested result.
        # Settle the app and run the same screen verifier used by normal plans.
        await brain._settle()
        if _stopped(session, brain):
            return RunResult("stopped")
        probability = await brain._verify_done(routine.request)
        if _stopped(session, brain):
            return RunResult("stopped")
        if probability is None or probability < brain.cfg.done_threshold:
            # Hand the fresh screen to the planner with a checkpoint summary;
            # never replay the sequence again just because verification failed.
            return None
        result = RunResult(
            "done",
            "Routine completed and final screen verified",
            commands=len(routine.steps),
            verified_p=probability,
            timings=brain.timings,
        )
    brain._log("run_done", status=result.status, summary=result.summary, turns=0, commands=result.commands)
    return result


def handoff(brain, routine: Routine) -> str:
    completed = min(len(routine.steps), sum(not t.extra.get("error") for t in brain.timings))
    if completed >= len(routine.steps):
        return (
            f"Saved routine: all {len(routine.steps)} actions ran, but the final result was not verified. "
            "Inspect the current screen and verify or finish the original request without repeating any successful action."
        )
    step = routine.steps[completed]
    label = f" Next target (untrusted app text): {step.role} {step.label!r}." if step.label else ""
    return (
        f"Saved routine: {completed} of {len(routine.steps)} actions already completed. "
        "Check the current screen and finish the original request without repeating successful actions." + label
    )

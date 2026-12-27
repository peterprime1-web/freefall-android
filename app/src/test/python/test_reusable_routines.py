import unittest

from freefall.commands import Command
from freefall.server.routines import catalog, handoff, match
from freefall.elements import ElementTable
from freefall.tasks.routines import Recording, Routine, RoutineError, Step


def plan(request="search for weather", target="com.example.browser", steps=None):
    return {
        "request": request,
        "target": target,
        "steps": steps or [{"action": "press", "role": "AXButton", "label": "Search"}],
    }


class ReusableRoutineTests(unittest.TestCase):
    def test_validated_catalog_matches_only_run_requests(self):
        routines = catalog({"routines": [{"name": "Search weather", "plan": plan()}]})
        self.assertIsNotNone(match(routines, "run Search weather"))
        self.assertIsNone(match(routines, "delete Search weather"))
        self.assertIsNone(match(routines, "run unknown"))

    def test_explicit_run_uses_bounded_intent_match_and_rejects_ambiguity(self):
        routines = catalog({"routines": [
            {"name": "Search weather", "plan": plan(request="search for weather")},
            {"name": "Weather forecast", "plan": plan(request="check weather forecast")},
        ]})
        self.assertEqual(match(routines, "run weather search").request, "search for weather")
        self.assertIsNone(match(routines, "run weather"))

    def test_catalog_rejects_duplicate_names_and_extra_fields(self):
        with self.assertRaises(RoutineError):
            catalog({"routines": [
                {"name": "Search", "plan": plan()},
                {"name": " search ", "plan": plan()},
            ]})
        bad = plan()
        bad["raw_command"] = "press 400 200"
        with self.assertRaises(RoutineError):
            Routine.read(bad)

    def test_catalog_is_bounded(self):
        rows = [{"name": f"Routine {i}", "plan": plan()} for i in range(33)]
        with self.assertRaises(RoutineError):
            catalog({"routines": rows})

    def test_sensitive_goal_is_not_accepted(self):
        with self.assertRaises(RoutineError):
            Routine.read(plan(request="send password hunter2"))

    def test_recording_is_saved_only_for_verified_done(self):
        recording = Recording("search for weather", "com.example.browser")
        recording.steps.append(Step("press", "AXButton", "Search"))
        self.assertIsNone(recording.candidate("asked"))
        self.assertIsNotNone(recording.candidate("done"))

    def test_arbitrary_typing_disqualifies_recording(self):
        recording = Recording("search cats", "com.example.browser")
        recording.acknowledge(Command("type", {"text": "private message"}, "type"))
        self.assertIsNone(recording.candidate("done"))
        self.assertFalse(recording.eligible)

    def test_semantic_target_must_resolve_uniquely_and_be_enabled(self):
        step = Step("press", "AXButton", "Search")
        good = ElementTable("t1", 1, 100, 100, {
            1: {"role": "AXButton", "title": "Search", "x": 1, "y": 1, "w": 20, "h": 10, "enabled": True},
        })
        self.assertIsNotNone(step.resolve(good, "search for weather"))
        duplicate = ElementTable("t2", 2, 100, 100, {
            1: {"role": "AXButton", "title": "Search", "x": 1, "y": 1, "w": 20, "h": 10, "enabled": True},
            2: {"role": "AXButton", "title": "Search", "x": 30, "y": 1, "w": 20, "h": 10, "enabled": True},
        })
        self.assertIsNone(step.resolve(duplicate, "search for weather"))
        disabled = ElementTable("t3", 3, 100, 100, {
            1: {"role": "AXButton", "title": "Search", "x": 1, "y": 1, "w": 20, "h": 10, "enabled": False},
        })
        self.assertIsNone(step.resolve(disabled, "search for weather"))

    def test_truncated_table_and_plan_steps_never_replay(self):
        step = Step("press", "AXButton", "Search")
        table = ElementTable("t1", 1, 100, 100, {
            1: {"role": "AXButton", "title": "Search", "x": 1, "y": 1, "w": 20, "h": 10, "enabled": True},
        }, truncated=True)
        self.assertIsNone(step.resolve(table, "search for weather"))
        self.assertIsNone(Step("plan").resolve(table, "search for weather"))

    def test_handoff_after_all_actions_does_not_repeat_or_index_past_end(self):
        routine = Routine.read(plan())
        class Timing:
            extra = {}
        class Brain:
            timings = [Timing()]
        message = handoff(Brain(), routine)
        self.assertIn("all 1 actions ran", message)
        self.assertIn("without repeating any successful action", message)

    def test_payload_contains_only_semantic_steps(self):
        routine = Routine.read(plan())
        payload = routine.payload()
        self.assertEqual(set(payload), {"request", "target", "steps"})
        self.assertEqual(payload["steps"], [{"action": "press", "role": "AXButton", "label": "Search"}])


if __name__ == "__main__":
    unittest.main()

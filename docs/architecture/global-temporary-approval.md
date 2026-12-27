# Global temporary approval

Android provides one global, time-limited approval window from the Safety tab.

- Durations: 5, 10, 15, 30, or 60 minutes.
- While active, Primus automatically accepts action-confirmation requests emitted by the planner, instead of showing each individual confirmation prompt.
- The grant covers all action categories that are already routed through the planner's confirmation gate; it is not a replacement for Android runtime permissions, SAF folder grants, MediaProjection consent, Accessibility/overlay/Shizuku authorization, safety-mode checks, protected-app rules, or platform restrictions.
- The grant uses a monotonic elapsed-time deadline and is held only in process memory. It is not saved to preferences or restored after an app process restart.
- Primus revokes the grant when its foreground service shuts down. The user can revoke it immediately from the Safety tab.
- When the grant expires or is revoked, future confirmation requests return to the normal per-action approval flow. If an approval overlay is unavailable, the request is denied.

This is intentionally a broad convenience grant: while active, actions that the planner marks as requiring confirmation may proceed without another prompt. The Safety tab makes the active state and remaining time visible.

# PROTOTYPE — Phone server Control app

Throwaway UI prototype for wayfinder issue #5. It is not production code and writes no persistent state.

Open it with one command from the repo root:

```powershell
start prototype/index.html
```

Variants:

- `?variant=A` — one calm hero card with a sticky primary action.
- `?variant=B` — dark compact console with Status / Network / Log tabs.
- `?variant=C` — **Minimal** (accepted): one status, one primary start/stop action, copyable Tailscale and LAN addresses, one update button.

Use the floating arrow bar or the keyboard `←` / `→` to switch variants. Open the `PROTOTYPE` pill at the top to force any state: stopped, starting, running, stopping, error, update available, updating, restart required.

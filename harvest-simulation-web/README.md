# Honey Chain — Harvest Goal Simulation

Standalone, local-only web app for demonstrating the estimated harvest-goal workflow.
It is intentionally **separate** from the main React dashboard so illustrative figures
are never confused with live hive data.

## Run

```bash
cd "D:\honey chain\harvest-simulation-web"
npm run dev
```

Open http://127.0.0.1:5174/ . Set `PORT` to use a different port.

## What it does

- Simulates a virtual ESP32 load cell and a farmer phone dashboard.
- Starts with baseline `25 kg`, target `10 kg`, weight `34.6 kg`, estimated increase
  `9.6 kg`, and progress `96%`.
- Shows `Harvest preparation recommended`, `Prepare for harvesting — 95% threshold reached.`,
  `Goal Reached` at 100%, `Start harvest`, `Edit harvest goal`, and `Start harvest session`.
- Allows manual weight entry, a 3-second simulated stream, and local goal editing.

## What it does not do

Interactive frontend simulation. It does not write to your database or create real batches.

There are no API, Supabase, authentication, or blockchain calls. The app has no dependencies;
it is plain HTML, CSS, and ES modules with a tiny Node static server.

## Tests

```bash
npm test
```

Node's built-in test runner verifies the estimate math, 95%/100% states, negative-delta
clamping, and the exact initial example values.

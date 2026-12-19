# InsuranceStatus (v1.0.1)

`InsuranceStatus` is a lightweight, zero-NMS Paper companion plugin for **ItemInsurance** that lets players see exactly how much time is left on their active item insurance coverage.

- **Minecraft / Paper compatibility:** Paper `1.21+` (including `26.2+` — pure Paper/Bukkit APIs, Java 17 bytecode, zero NMS).
- **Soft-dependency:** `ItemInsurance`

---

## Features

1. **Automatic `/insurance` Chat Readout:** Whenever a player runs `/insurance` (or `/iteminsurance`), `InsuranceStatus` automatically prints their remaining duration and exact expiration date/time in chat (`Active: 2d 20h 47m left (expires Mon, Dec 21 at 9:18 PM)` or `not active`).
2. **`/insurancetime` Command:** Check your remaining coverage anytime without opening the purchase GUI. Staff can also check another player with `/insurancetime <player>`.
3. **Clean Tab-Complete:** Automatically hides `insurancestatus:*` namespaced entries from player tab-complete and hides `/insurancetime` from players who haven't unlocked `iteminsurance.use` yet.
4. **24-Hour Expiry Heads-Up:** Players logging in with less than 24 hours of insurance remaining receive a friendly reminder in chat to renew via `/insurance`.
5. **Live In-Memory + Disk Fallback:** Reads `ItemInsurance`'s live in-memory map first (so brand-new purchases show immediately without needing a restart) and falls back cleanly to `plugins/ItemInsurance/data.yml`.

---

## Commands & Permissions

| Command | Description | Access |
| :--- | :--- | :--- |
| `/insurancetime` | View your remaining Item Insurance duration & expiration time | Anyone with `iteminsurance.use` |
| `/insurancetime <player>` | View another player's remaining Item Insurance duration | Staff (`duty.admin`, `duty.mod`, `iteminsurance.give`, or OP/console) |

---

## Building from Source

Requires **Node.js 20+** and **JDK 17+**:

```bash
node build.mjs
```

Outputs `dist/InsuranceStatus-1.0.1.jar`.

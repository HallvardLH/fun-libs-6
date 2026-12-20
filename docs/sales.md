# Sales: the "Holiday sale!" sheet

A time-limited, discounted Fun Libs Plus plan, offered in a sheet that opens by itself (the pattern apps like Listonic use: a picture, "Holiday sale!", a countdown, what you get, "Upgrade and save 40%", "Maybe later"). Both apps have it and behave the same.

**The code is done (Dec 20 2026). Nothing shows until the owner sets up the products and the RevenueCat offering below.** Without the offering the apps do nothing: no sheet, no errors.

## How it behaves

- The sale lives in RevenueCat: an offering with the identifier **`sale`**. Its metadata says which sale it is and when it runs; its package is the discounted yearly plan. Turning a sale on, changing its dates or ending it needs no app release.
- When the main tabs appear, the app waits 4 seconds (so the consent form and an app-open ad go first), waits for any full-screen ad to close, then asks RevenueCat for the `sale` offering.
- It opens the sheet only if every rule in `core/src/game/sale.ts` (`shouldShowSale`) agrees:
  - the sale is running (`starts_at` ≤ now < `ends_at`),
  - not Plus, not Kids mode, not a guest (guests have no account to attach a subscription to),
  - not the first launch of the app on this device,
  - at most **3 times per sale**, at least **20 hours apart** (`SALE_RULES`).
- The countdown is the real time left until `ends_at` (days, hours, minutes, ticking each minute). When it reaches zero the sheet closes. Never fake the countdown (App Review guideline 3.1.2 / 5.6 and Google Play's deceptive-behaviour policy): it must match when the price really goes back up.
- "Upgrade and save N%" works out N from the two store prices (sale plan vs. regular `plus_yearly` in the buyer's own currency), rounded down. If it can't (the regular plan isn't sold in that store), the button says "Get the offer".
- Under the buttons: "35,99 kr a year instead of 59,99 kr", the auto-renew line and Terms / Privacy links, which Apple and Google require on any subscription offer.
- Buying goes through `PurchaseService.buy` like the Plus screen; after the thank-you the sheet closes.

| Piece | iOS | Android |
| --- | --- | --- |
| Rules (when to show, countdown, percent) | `core/src/game/sale.ts`, tests in `core/src/game/__tests__/sale.test.ts` | same |
| Strings (24 languages) | `sale.*` in `core/src/i18n/*.ts`; the benefits reuse `plus.benefits` | same |
| Reads the offering | `PurchaseService.currentSale()` | `PurchaseService.currentSale()` |
| Rules bridge, device memory, auto-open | `Services/Sales.swift` (`SaleRules`, `SaleMemory`, `.saleHost()` on `MainTabs`) | `services/Sales.kt` (`SaleRules`, `SaleMemory`, `SaleHost()` in `MainTabs`) |
| The sheet | `Views/Store/SaleSheet.swift` | `views/store/SaleSheet.kt` |

Launches are counted in `FunLibsApp.init` (iOS) and `MainActivity.onCreate` on a fresh start (Android), under `app.launches`. Each sale's count and last time are stored as `sale.<id>.shown` and `sale.<id>.lastShown`.

## Owner setup (do once, in this order)

These need the owner's logins, so a cloud agent can't do them. A local agent with browser access can walk through them with the owner.

### 1. App Store Connect: the iOS product

1. Fun Libs (app id 6462502166) → Monetization → Subscriptions → the group that has `plus_monthly` and `plus_yearly`.
2. Create an auto-renewable subscription in **that same group** (so nobody can hold both): reference name "Plus Yearly Sale", product ID **`plus_yearly_sale`**, duration 1 year.
3. Price: about 40% under `plus_yearly` (e.g. regular $39.99 → $23.99). Let App Store Connect fill the other countries from the base price.
4. Add a display name and description (at least English; "Fun Libs Plus (yearly)" is fine), and the review screenshot (a screenshot of the sale sheet).
5. Level of service: put it at the same level as `plus_yearly` (so switching between them is a crossgrade, not an upgrade).
6. Submit it for review. A new subscription is reviewed together with an app version the first time: add it under "In-App Purchases and Subscriptions" on version 6.0.0 before submitting that version (or the next one).

### 2. Google Play Console: the Android product

1. Fun Libs → Monetize → Products → Subscriptions → Create subscription: product ID **`plus_yearly_sale`**, name "Fun Libs Plus (yearly)".
2. Add a base plan, auto-renewing, billing period 1 year, ID `yearly` (any ID works; RevenueCat shows it as `plus_yearly_sale:yearly`). Set the price about 40% under `plus_yearly` and let Play convert the other countries.
3. Activate the base plan.

### 3. RevenueCat: entitlement and the `sale` offering

1. Project → Products: import `plus_yearly_sale` from both the App Store app and the Play app.
2. **Entitlements → `plus` → attach both new products.** Without this, a buyer pays and doesn't get Plus.
3. Offerings → New offering, identifier exactly **`sale`** (description: "Holiday sale 2026"). Do **not** make it the current (default) offering.
4. In it, add a package of type **Annual** (`$rc_annual`) with `plus_yearly_sale` for the App Store and `plus_yearly_sale:yearly` for Play.
5. Offering → Metadata, paste and adjust:

   ```json
   {
     "id": "holiday-2026",
     "kind": "holiday",
     "starts_at": "2026-12-21T00:00:00Z",
     "ends_at": "2026-12-28T23:00:00Z"
   }
   ```

   - `id`: unique per sale. The "3 times per sale" count is per id, so a new sale needs a new id (`newyear-2027`).
   - `kind`: `holiday` ("Holiday sale!", 🎁), `newYear` ("New Year sale!", 🎆) or anything else ("Special offer!", ✨).
   - `starts_at` (optional) and `ends_at` (required): ISO 8601 in UTC. Without `starts_at` the sale runs as soon as the offering is live.
   - Invalid metadata (no id, no end, start after end) means no sale.

### 4. Ending a sale and the next one

- At `ends_at` the apps stop showing the sheet by themselves. The store products keep selling only if someone opens them otherwise (nothing in the apps does), so they can stay.
- People who bought keep the sale price on every renewal: `plus_yearly_sale` is its own plan at its own price. That's the simplest honest setup on both stores. (The alternative, "40% off the first year, then the normal price", needs an introductory/promotional offer on `plus_yearly` on iOS and a developer-determined offer on Play, and different text; not built.)
- Next sale: edit the `sale` offering's metadata (new `id`, `kind`, dates). The same product can be reused, or create another and swap the package.

## Testing

1. Set the metadata with a `starts_at` in the past and an `ends_at` a day ahead. Use sandbox (iOS: a TestFlight build or a debug build with a sandbox account; Android: a license tester on an internal-testing build).
2. Sign in (not as guest, not in Kids mode), close the app and open it again (the first launch never shows it). The sheet opens about 4 seconds after the tabs.
3. Check: title and picture match `kind`, the countdown matches `ends_at`, the percent matches the two prices, Terms and Privacy open, buying gives Plus (the Plus screen says "You have Plus" and ads go away), "Maybe later" and the X close it.
4. Open the app again right away: no sheet (20 hours apart). To see it again while testing, delete and reinstall the app (iOS) or clear its storage (Android), or change the metadata `id`.
5. Do it in another language (Settings → language) to see the translations, and with VoiceOver / TalkBack on the countdown ("The offer ends in 7 d 11 h 39 min").

## Left for a local machine or the owner

- [ ] Steps 1–3 above (store products, RevenueCat entitlement, offering and metadata).
- [ ] Run it on an iPhone and an Android phone and compare the two sheets by eye (layout was written without a simulator; both compile in CI).
- [ ] Translations were written by the agent; a native speaker could check the main languages (`sale` block in each `core/src/i18n/*.ts`).
- [ ] Ideas not built: show the sale on the Plus screen and the Store too while it runs, a push notification on the last day, analytics on how many saw/bought.

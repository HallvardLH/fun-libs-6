// Sales: a time-limited, discounted Fun Libs Plus plan shown in a sheet (like "Holiday sale!" in other apps).
// Both apps read the sale from RevenueCat (the offering `sale` and its metadata, see docs/sales.md), then ask
// these rules whether to show it, what the countdown says and how big the discount is, so iOS and Android
// behave the same.

/** Which title the sheet shows: `sale.holiday`, `sale.newYear` or `sale.special`. */
export type SaleKind = 'holiday' | 'newYear' | 'special';

export interface SaleInfo {
	/** Unique per sale ("holiday-2026"): how often the sheet was shown is counted per id. */
	id: string;
	kind: SaleKind;
	/** Milliseconds since 1970; null when the sale has no start (it runs as soon as the offering is live). */
	startsAt: number | null;
	endsAt: number;
}

const KINDS: SaleKind[] = ['holiday', 'newYear', 'special'];

const time = (v: unknown): number | null => {
	if (typeof v === 'number' && Number.isFinite(v)) return v;
	if (typeof v !== 'string' || !v.trim()) return null;
	const t = Date.parse(v);
	return Number.isNaN(t) ? null : t;
};

/**
 * The sale described by the RevenueCat offering's metadata, or null when it isn't a valid sale:
 * `{ "id": "holiday-2026", "kind": "holiday", "starts_at": "2026-12-20T00:00:00Z", "ends_at": "2026-12-28T00:00:00Z" }`.
 * `id` and `ends_at` are required; an unknown or missing `kind` shows "Special offer!".
 */
export function saleFromMetadata(meta: unknown): SaleInfo | null {
	if (!meta || typeof meta !== 'object') return null;
	const m = meta as Record<string, unknown>;
	const id = typeof m.id === 'string' ? m.id.trim() : '';
	const endsAt = time(m.ends_at);
	if (!id || endsAt == null) return null;
	const startsAt = time(m.starts_at);
	if (startsAt != null && startsAt >= endsAt) return null;
	const kind = KINDS.includes(m.kind as SaleKind) ? (m.kind as SaleKind) : 'special';
	return { id, kind, startsAt, endsAt };
}

/** How often and when the sheet may appear on its own. */
export const SALE_RULES = {
	/** Never on the first launch: the app is new to them, let them play first. */
	minLaunches: 2,
	/** At most this many times per sale. */
	maxTimes: 3,
	/** At least this long between two showings (20 hours, so a daily player sees it once a day). */
	gapMs: 20 * 3600 * 1000,
};

export interface SaleShowInput {
	sale: SaleInfo;
	now: number;
	/** App launches on this device, this one included. */
	launches: number;
	/** How often the sheet was shown for this sale on this device, and when last (null: never). */
	timesShown: number;
	lastShownAt: number | null;
	/** An active Plus subscription. */
	plus: boolean;
	/** Kids mode: never. */
	kid: boolean;
	/** Guests can't buy (no account to attach a subscription to): never. */
	guest: boolean;
}

/** Whether the sale sheet should open now, by itself. */
export function shouldShowSale(i: SaleShowInput): boolean {
	if (i.plus || i.kid || i.guest) return false;
	if (!saleIsActive(i.sale, i.now)) return false;
	if (i.launches < SALE_RULES.minLaunches) return false;
	if (i.timesShown >= SALE_RULES.maxTimes) return false;
	if (i.lastShownAt != null && i.now - i.lastShownAt < SALE_RULES.gapMs) return false;
	return true;
}

/** Whether the sale is running at `now`. */
export function saleIsActive(sale: SaleInfo, now: number): boolean {
	return (sale.startsAt == null || now >= sale.startsAt) && now < sale.endsAt;
}

/**
 * The countdown boxes: days, hours and minutes left. Minutes round up, so it never reads 0 0 0 while the sale
 * still runs; all zero once it has ended.
 */
export function saleCountdown(now: number, endsAt: number): { days: number; hours: number; minutes: number } {
	const left = Math.max(0, Math.ceil((endsAt - now) / 60000));
	return { days: Math.floor(left / 1440), hours: Math.floor((left % 1440) / 60), minutes: left % 60 };
}

/**
 * Whole percent saved by the sale price against the regular one (40 for 59.99 → 35.99), rounded down so the
 * button never promises more than the store charges. 0 when either price is missing or the sale isn't cheaper.
 */
export function saleDiscountPercent(regular: number, sale: number): number {
	if (!(regular > 0) || !(sale > 0) || sale >= regular) return 0;
	// The small epsilon keeps 40% from turning into 39 through floating point.
	return Math.floor((1 - sale / regular) * 100 + 1e-9);
}

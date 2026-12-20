import { describe, expect, it } from 'vitest';
import { SALE_RULES, saleCountdown, saleDiscountPercent, saleFromMetadata, saleIsActive, shouldShowSale, type SaleShowInput } from '../sale';

const start = Date.parse('2026-12-20T00:00:00Z');
const end = Date.parse('2026-12-28T00:00:00Z');
const sale = { id: 'holiday-2026', kind: 'holiday' as const, startsAt: start, endsAt: end };

describe('saleFromMetadata', () => {
	it('reads the offering metadata', () => {
		expect(saleFromMetadata({ id: 'holiday-2026', kind: 'holiday', starts_at: '2026-12-20T00:00:00Z', ends_at: '2026-12-28T00:00:00Z' })).toEqual(sale);
	});
	it('needs an id and an end', () => {
		expect(saleFromMetadata({ kind: 'holiday', ends_at: '2026-12-28T00:00:00Z' })).toBeNull();
		expect(saleFromMetadata({ id: 'x' })).toBeNull();
		expect(saleFromMetadata({ id: 'x', ends_at: 'soon' })).toBeNull();
		expect(saleFromMetadata(null)).toBeNull();
	});
	it('falls back to a special offer and an open start', () => {
		expect(saleFromMetadata({ id: 'x', kind: 'easter', ends_at: '2026-12-28T00:00:00Z' })).toEqual({ id: 'x', kind: 'special', startsAt: null, endsAt: end });
	});
	it('rejects a start after the end', () => {
		expect(saleFromMetadata({ id: 'x', starts_at: '2026-12-29T00:00:00Z', ends_at: '2026-12-28T00:00:00Z' })).toBeNull();
	});
});

describe('shouldShowSale', () => {
	const base: SaleShowInput = { sale, now: start + 3600_000, launches: 5, timesShown: 0, lastShownAt: null, plus: false, kid: false, guest: false };
	it('shows during the sale', () => expect(shouldShowSale(base)).toBe(true));
	it('not to subscribers, kids or guests', () => {
		expect(shouldShowSale({ ...base, plus: true })).toBe(false);
		expect(shouldShowSale({ ...base, kid: true })).toBe(false);
		expect(shouldShowSale({ ...base, guest: true })).toBe(false);
	});
	it('only inside the window', () => {
		expect(shouldShowSale({ ...base, now: start - 1 })).toBe(false);
		expect(shouldShowSale({ ...base, now: end })).toBe(false);
	});
	it('not on the first launch', () => expect(shouldShowSale({ ...base, launches: 1 })).toBe(false));
	it('at most a few times, with a gap', () => {
		expect(shouldShowSale({ ...base, timesShown: SALE_RULES.maxTimes })).toBe(false);
		expect(shouldShowSale({ ...base, timesShown: 1, lastShownAt: base.now - 3600_000 })).toBe(false);
		expect(shouldShowSale({ ...base, timesShown: 1, lastShownAt: base.now - SALE_RULES.gapMs })).toBe(true);
	});
	it('isActive without a start', () => expect(saleIsActive({ ...sale, startsAt: null }, 0)).toBe(true));
});

describe('saleCountdown', () => {
	it('splits days, hours and minutes', () => {
		expect(saleCountdown(end - (7 * 1440 + 11 * 60 + 39) * 60000, end)).toEqual({ days: 7, hours: 11, minutes: 39 });
	});
	it('rounds minutes up and stops at zero', () => {
		expect(saleCountdown(end - 1000, end)).toEqual({ days: 0, hours: 0, minutes: 1 });
		expect(saleCountdown(end + 1000, end)).toEqual({ days: 0, hours: 0, minutes: 0 });
	});
});

describe('saleDiscountPercent', () => {
	it('rounds down', () => {
		expect(saleDiscountPercent(59.99, 35.99)).toBe(40);
		expect(saleDiscountPercent(100, 60)).toBe(40);
		expect(saleDiscountPercent(299, 179)).toBe(40);
		expect(saleDiscountPercent(10, 6.5)).toBe(35);
	});
	it('is 0 when it is no discount', () => {
		expect(saleDiscountPercent(0, 5)).toBe(0);
		expect(saleDiscountPercent(5, 5)).toBe(0);
		expect(saleDiscountPercent(5, 0)).toBe(0);
	});
});

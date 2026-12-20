import SwiftUI

/// The sale sheet: a big picture, "Holiday sale!", a countdown to the end, what Plus includes, and the discounted
/// yearly plan. `SaleHostModifier` opens it by itself; see `docs/sales.md`.
struct SaleSheet: View {
	let offer: SaleOffer

	@Environment(\.str) private var str
	@Environment(\.dismiss) private var dismiss
	@Environment(\.openURL) private var openURL
	@State private var busy = false
	@State private var notice: PurchaseNotice?
	@State private var bought = false

	var body: some View {
		ScrollView {
			VStack(spacing: 0) {
				SaleArt(kind: offer.sale.kind)
					.padding(.top, 28)
				Text(title)
					.font(.system(size: 30, weight: .heavy, design: .rounded))
					.foregroundStyle(Color.ink)
					.multilineTextAlignment(.center)
					.padding(.top, 20)
					.accessibilityAddTraits(.isHeader)
				Text(str.sale.endsIn)
					.font(.body)
					.foregroundStyle(Color.ink2)
					.padding(.top, 10)
				SaleCountdown(endsAt: offer.sale.endsAt) { dismiss() }
					.padding(.top, 14)
				benefits
					.padding(.top, 28)
				VStack(spacing: 10) {
					Text(priceLine)
						.font(.subheadline.weight(.semibold))
						.foregroundStyle(Color.ink)
						.multilineTextAlignment(.center)
					buyButton
					Button {
						dismiss()
					} label: {
						Text(str.sale.maybeLater)
							.font(.headline)
							.frame(maxWidth: .infinity)
					}
					.buttonStyle(.glass)
					.controlSize(.large)
					Text(str.plus.renews(true))
						.font(.caption)
						.foregroundStyle(Color.ink2)
						.multilineTextAlignment(.center)
					footer
				}
				.padding(.top, 28)
			}
			.padding(.horizontal, 24)
			.padding(.bottom, 12)
			.frame(maxWidth: 520)
			.frame(maxWidth: .infinity)
		}
		.overlay(alignment: .topTrailing) {
			Button {
				dismiss()
			} label: {
				Image(systemName: "xmark")
					.font(.system(size: 15, weight: .bold))
					.frame(width: 32, height: 32)
			}
			.buttonStyle(.glass)
			.buttonBorderShape(.circle)
			.accessibilityLabel(str.common.close)
			.padding(16)
		}
		.background(Color.ground)
		.presentationDetents([.large])
		.presentationDragIndicator(.visible)
		.purchaseNotice($notice)
		.onChange(of: notice) { old, new in
			// After the thank-you, the sheet goes too.
			if old != nil, new == nil, bought { dismiss() }
		}
	}

	private var title: String {
		switch offer.sale.kind {
		case "holiday": str.sale.holiday
		case "newYear": str.sale.newYear
		default: str.sale.special
		}
	}

	private var priceLine: String {
		if let regular = offer.regularPrice, offer.percent > 0 {
			return str.sale.insteadOf(offer.price, regular)
		}
		return str.plus.perYear(offer.price)
	}

	private var benefits: some View {
		let icons: [(systemImage: String, tint: Color)] = [
			("sparkles", StorePalette.lemon),
			("gift.fill", StorePalette.sky),
			("nosign", StorePalette.mint),
		]
		let items = StoreStrings.benefits(str)
		return VStack(alignment: .leading, spacing: 14) {
			ForEach(items.indices, id: \.self) { i in
				HStack(spacing: 14) {
					let icon = icons[min(i, icons.count - 1)]
					Image(systemName: icon.systemImage)
						.font(.system(size: 18, weight: .semibold))
						.foregroundStyle(StorePalette.tintInk)
						.frame(width: 44, height: 44)
						.background(icon.tint, in: .circle)
					Text("\(Text(items[i].title).foregroundStyle(Color.ink).fontWeight(.semibold)) \(Text(items[i].body).foregroundStyle(Color.ink2))")
						.font(.subheadline)
						.frame(maxWidth: .infinity, alignment: .leading)
				}
			}
		}
		.frame(maxWidth: .infinity, alignment: .leading)
	}

	private var buyButton: some View {
		Button {
			buy()
		} label: {
			ZStack {
				Text(offer.percent > 0 ? str.sale.save(offer.percent) : str.sale.getOffer)
					.font(.headline)
					.opacity(busy ? 0 : 1)
				if busy { ProgressView().tint(Color.navy) }
			}
			.frame(maxWidth: .infinity)
		}
		.buttonStyle(.glassProminent)
		.tint(Color.marker)
		.foregroundStyle(Color.navy)
		.controlSize(.large)
		.disabled(busy)
	}

	private var footer: some View {
		HStack(spacing: 0) {
			SaleFooterLink(label: str.plus.terms) { openURL(Config.termsURL) }
			SaleFooterLink(label: str.plus.privacy) { openURL(Config.privacyURL) }
		}
	}

	private func buy() {
		busy = true
		Task {
			let result = await PurchaseService.buy(offer.productID)
			busy = false
			bought = result == .purchased
			notice = result.notice(str)
		}
	}
}

/// The picture at the top: one big emoji on a marker-yellow disc.
private struct SaleArt: View {
	let kind: String

	var body: some View {
		Text(kind == "holiday" ? "🎁" : kind == "newYear" ? "🎆" : "✨")
			.font(.system(size: 76))
			.frame(width: 150, height: 150)
			.background(Color.marker.opacity(0.35), in: .circle)
			.accessibilityHidden(true)
	}
}

/// Three boxes, days, hours and minutes, that count down each minute. Calls `onEnd` once the sale is over.
private struct SaleCountdown: View {
	let endsAt: Date
	let onEnd: () -> Void

	@Environment(\.str) private var str

	var body: some View {
		TimelineView(.everyMinute) { context in
			let left = SaleRules.countdown(now: context.date, endsAt: endsAt)
			HStack(spacing: 10) {
				box(left.days, str.sale.days)
				box(left.hours, str.sale.hours)
				box(left.minutes, str.sale.minutes)
			}
			.accessibilityElement(children: .ignore)
			.accessibilityLabel(str.sale.endsInLabel(left.days, left.hours, left.minutes))
			.onChange(of: context.date >= endsAt, initial: true) { _, ended in
				if ended { onEnd() }
			}
		}
	}

	private func box(_ value: Int, _ unit: String) -> some View {
		VStack(spacing: 4) {
			Text("\(value)")
				.font(.title2.weight(.bold))
				.monospacedDigit()
				.foregroundStyle(Color.ink)
			Text(unit)
				.font(.caption.weight(.semibold))
				.foregroundStyle(Color.ink2)
		}
		.frame(width: 84, height: 72)
		.background(StorePalette.surface2, in: .rect(cornerRadius: 18))
		.overlay {
			RoundedRectangle(cornerRadius: 18).strokeBorder(StorePalette.line, lineWidth: 1)
		}
	}
}

private struct SaleFooterLink: View {
	let label: String
	let action: () -> Void

	var body: some View {
		Button(action: action) {
			Text(label)
				.font(.footnote.weight(.bold))
				.foregroundStyle(Color.ink)
				.padding(.horizontal, 10)
				.frame(minHeight: 44)
		}
		.buttonStyle(.plain)
		.accessibilityAddTraits(.isLink)
	}
}

#Preview {
	Color.clear.sheet(isPresented: .constant(true)) {
		SaleSheet(offer: SaleOffer(
			sale: SaleInfo(id: "preview", kind: "holiday", startsAt: nil, endsAt: .now.addingTimeInterval(7 * 86400 + 11 * 3600)),
			productID: "plus_yearly_sale",
			price: "$23.99",
			regularPrice: "$39.99",
			percent: 40
		))
	}
}

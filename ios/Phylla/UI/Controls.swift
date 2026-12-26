import SwiftUI

/// One of a few, side by side in a track.
struct Segments<Value: Hashable>: View {
    let options: [(Value, String)]
    @Binding var picked: Value
    let c: AppColors

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options, id: \.0) { value, name in
                let on = value == picked
                Button {
                    if !on { Haptics.select() }
                    picked = value
                } label: {
                    Text(name).font(.app(15, .semibold)).foregroundStyle(on ? c.text : c.secondary).lineLimit(1).minimumScaleFactor(0.8)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(on ? (c.dark ? c.board : c.card) : .clear, in: Capsule())
                        .contentShape(Capsule())
                }
                .buttonStyle(CardPress())
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(3)
        .background(c.chip, in: Capsule())
    }
}

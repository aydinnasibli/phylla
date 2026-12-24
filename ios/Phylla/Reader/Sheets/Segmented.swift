import SwiftUI

// A row of options with the chosen one on a sliding thumb (the reader's tabs
// and choices, in the reader theme's colours).

struct Segmented<T: Hashable, Label: View>: View {
    let value: T
    let options: [T]
    let onPick: (T) -> Void
    let track: Color
    let thumb: Color
    var fill = false
    var itemPadding = EdgeInsets(top: 7, leading: 11, bottom: 7, trailing: 11)
    var accessibility: ((T) -> String)?
    @ViewBuilder let label: (T, Bool) -> Label
    @Namespace private var ns
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options, id: \.self) { o in
                let on = o == value
                Button {
                    if !on {
                        Haptics.select()
                        onPick(o)
                    }
                } label: {
                    label(o, on)
                        .padding(itemPadding)
                        .frame(maxWidth: fill ? .infinity : nil)
                        .frame(minHeight: 32)
                        .background {
                            if on { RoundedRectangle(cornerRadius: 7).fill(thumb).matchedGeometryEffect(id: "thumb", in: ns) }
                        }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .optionalAccessibilityLabel(accessibility?(o))
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(2)
        .background(track, in: RoundedRectangle(cornerRadius: 9))
        .animation(still ? nil : .easeOut(duration: 0.18), value: value)
    }
}

extension View {
    @ViewBuilder func optionalAccessibilityLabel(_ label: String?) -> some View {
        if let label { accessibilityLabel(label) } else { self }
    }
}

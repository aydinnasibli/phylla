import Foundation
import Testing
@testable import PhyllaCore

// Settings read from disk can't crash the reader: every field is checked.
@Suite struct SettingsTests {
    @Test func keepsGoodValuesDropsBadOnesClampsNumbers() {
        let s = sanitizeSettings(
            .object([
                // A theme from another version.
                "theme": .string("neon"),
                "nightTheme": .string("black"),
                "fontSize": .number(400),
                "lineSpacing": .number(.nan),
                "margin": .string("20"),
                "customBg": .string("url(javascript:alert(1))"),
                "customText": .string("#ABC"),
                "mode": .string("scroll"),
                "hyphenate": .string("yes"),
                "highlightColor": .string("purple"),
            ]))
        #expect(s.theme == .light)
        #expect(s.nightTheme == .black)
        #expect(s.fontSize == FONT_SIZE.max)
        #expect(s.lineSpacing == 1.5)
        #expect(s.margin == 20)
        #expect(s.customBg == "#FAF7F0")
        #expect(s.customText == "#ABC")
        #expect(s.mode == .scroll)
        #expect(s.hyphenate == true)
        #expect(s.highlightColor == .yellow)
        // What used to crash: drawing with a theme that doesn't exist.
        #expect(!themeOf(s.theme, s).bg.isEmpty)
    }

    @Test func firstRunBookTextFollowsThePhoneTextSize() {
        #expect(firstRunFontSize(1) == 19)
        // Never smaller than the default.
        #expect(firstRunFontSize(0.85) == 19)
        #expect(firstRunFontSize(1.35) == 26)
        #expect(firstRunFontSize(3.1) == FONT_SIZE.max)
        #expect(firstRunFontSize(.nan) == 19)
    }

    @Test func translationTargetsKeepOnlyLanguageCodes() {
        let s = sanitizeSettings(
            .object([
                "translateTargets": .object([
                    "en": .string("tr"), "tr": .string("en"), "": .string("az"), "xx": .string("<script>"), "../x": .string("en"),
                ])
            ]))
        #expect(s.translateTargets == ["en": "tr", "tr": "en", "": "az"])
        #expect(sanitizeSettings(.object(["translateTargets": .string("tr")])).translateTargets == [:])
        #expect(sanitizeSettings(.object(["translateTargets": .array([.string("tr")])])).translateTargets == [:])
    }

    @Test func mutedTextReadsAt4point5To1OnEveryThemesPageAndMenus() {
        // WCAG 2.1 relative luminance and contrast ratio.
        func luminance(_ hex: String) -> Double {
            let n = Int(hex.dropFirst(), radix: 16)!
            let c = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map { v -> Double in
                let c = Double(v) / 255
                return c <= 0.03928 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        }
        func contrast(_ a: String, _ b: String) -> Double {
            let l = [luminance(a), luminance(b)].sorted(by: >)
            return (l[0] + 0.05) / (l[1] + 0.05)
        }
        for (name, t) in THEMES {
            #expect(contrast(t.muted, t.bg) >= 4.5, "\(name) page")
            #expect(contrast(t.muted, t.chrome) >= 4.5, "\(name) menus")
        }
    }
}

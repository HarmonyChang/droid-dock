import AppKit
import CoreGraphics
import SwiftUI

/// HarmonyDroid 品牌矢量标志（方案 A · 极光安弧，用于侧栏页眉、更新弹框与未连接引导区）。
struct HarmonyDroidLogoView: View {
    var size: CGFloat = 32
    var accent: Color = Color(red: 0.18, green: 0.83, blue: 0.75)

    var body: some View {
        let _ = accent
        Image(nsImage: AppIconRenderer.makeInAppLogo(size: size))
            .resizable()
            .interpolation(.high)
            .frame(width: size, height: size)
            .shadow(color: Color.black.opacity(0.18), radius: size * 0.08, y: size * 0.04)
    }
}

/// CoreGraphics 离屏渲染应用图标（对齐 Harmony* 品牌矩阵「深海极光扁平几何」规范），启动时同步赋给 `NSApplication.shared.applicationIconImage`。
enum AppIconRenderer {
    static func makeApplicationIcon(size: CGFloat = 512) -> NSImage {
        let rep = makeBitmapRep(pixelSize: Int(size), includeMacOSPadding: true)
        let image = NSImage(size: NSSize(width: size, height: size))
        if let rep {
            image.addRepresentation(rep)
        }
        return image
    }

    static func makeInAppLogo(size: CGFloat) -> NSImage {
        let pixelSize = max(48, Int(ceil(size * 3.0)))
        let rep = makeBitmapRep(pixelSize: pixelSize, includeMacOSPadding: false)
        let image = NSImage(size: NSSize(width: size, height: size))
        if let rep {
            rep.size = NSSize(width: size, height: size)
            image.addRepresentation(rep)
        }
        return image
    }

    static func makeBitmapRep(pixelSize: Int, includeMacOSPadding: Bool = true) -> NSBitmapImageRep? {
        guard let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: pixelSize,
            pixelsHigh: pixelSize,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        ) else {
            return nil
        }

        guard let context = NSGraphicsContext(bitmapImageRep: rep) else {
            return nil
        }

        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = context

        let s = CGFloat(pixelSize)
        let cg = context.cgContext
        cg.setAllowsAntialiasing(true)
        cg.setShouldAntialias(true)
        cg.interpolationQuality = .high

        let colorSpace = CGColorSpaceCreateDeviceRGB()

        // macOS 标准圆角矩形画布内缩 9.5%（应用内满铺角标模式不留外边距）
        let inset = includeMacOSPadding ? s * 0.095 : 0.0
        let cardRect = CGRect(x: inset, y: inset, width: s - inset * 2, height: s - inset * 2)
        let cardRadius = cardRect.width * 0.225
        let cardPath = CGPath(roundedRect: cardRect, cornerWidth: cardRadius, cornerHeight: cardRadius, transform: nil)

        // 将 SVG 1024x1024 (内容区 96..928，宽 832) 映射到目标 cardRect（CG y 轴向上）
        let scale = cardRect.width / 832.0
        func pt(_ svgX: CGFloat, _ svgY: CGFloat) -> CGPoint {
            CGPoint(
                x: cardRect.minX + (svgX - 96.0) * scale,
                y: cardRect.maxY - (svgY - 96.0) * scale
            )
        }

        // 1. 深海墨蓝渐变底板 + 中心极光微光
        cg.saveGState()
        cg.addPath(cardPath)
        cg.clip()

        if let bgGradient = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: 0x131B22).cgColor,
                nsColor(hex: 0x0E151C).cgColor,
                nsColor(hex: 0x0B1015).cgColor,
            ] as CFArray,
            locations: [0.0, 0.55, 1.0]
        ) {
            cg.drawLinearGradient(
                bgGradient,
                start: CGPoint(x: cardRect.midX, y: cardRect.maxY),
                end: CGPoint(x: cardRect.midX, y: cardRect.minY),
                options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
            )
        }

        if let ambient = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: 0x2DD4BF, alpha: 0.14).cgColor,
                nsColor(hex: 0x38BDF8, alpha: 0.05).cgColor,
                nsColor(hex: 0x0B1015, alpha: 0.0).cgColor,
            ] as CFArray,
            locations: [0.0, 0.52, 1.0]
        ) {
            let ambCenter = pt(512, 495)
            cg.drawRadialGradient(
                ambient,
                startCenter: ambCenter,
                startRadius: 0,
                endCenter: ambCenter,
                endRadius: 400.0 * scale,
                options: []
            )
        }
        cg.restoreGState()

        // 2. 极光细描边
        cg.saveGState()
        let borderWidth = max(1.0, 7.0 * scale)
        let rimRect = cardRect.insetBy(dx: borderWidth * 0.5, dy: borderWidth * 0.5)
        let rimRadius = max(2.0, cardRadius - borderWidth * 0.5)
        let rimPath = CGPath(roundedRect: rimRect, cornerWidth: rimRadius, cornerHeight: rimRadius, transform: nil)
        let strokedRim = rimPath.copy(
            strokingWithWidth: borderWidth,
            lineCap: .round,
            lineJoin: .round,
            miterLimit: 4
        )
        cg.addPath(strokedRim)
        cg.clip()
        if let rimGradient = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: 0x5EEAD4, alpha: 0.36).cgColor,
                nsColor(hex: 0x38BDF8, alpha: 0.26).cgColor,
                nsColor(hex: 0x60A5FA, alpha: 0.30).cgColor,
            ] as CFArray,
            locations: [0.0, 0.5, 1.0]
        ) {
            cg.drawLinearGradient(
                rimGradient,
                start: CGPoint(x: cardRect.minX, y: cardRect.maxY),
                end: CGPoint(x: cardRect.maxX, y: cardRect.minY),
                options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
            )
        }
        cg.restoreGState()

        // 3. 前景极光图形（双天线 + Droid 半圆弧顶 + 悬浮底座）带柔和极光外发光
        cg.saveGState()
        cg.setShadow(
            offset: .zero,
            blur: 28.0 * scale,
            color: nsColor(hex: 0x2DD4BF, alpha: 0.36).cgColor
        )
        cg.beginTransparencyLayer(auxiliaryInfo: nil)

        // 天线与半圆弧顶合并轮廓，统一填充极光翠青蓝渐变
        let antennae = CGMutablePath()
        antennae.move(to: pt(392, 378))
        antennae.addLine(to: pt(344, 302))
        antennae.move(to: pt(632, 378))
        antennae.addLine(to: pt(680, 302))
        let strokedAntennae = antennae.copy(
            strokingWithWidth: 50.0 * scale,
            lineCap: .round,
            lineJoin: .round,
            miterLimit: 4
        )

        let dome = CGMutablePath()
        // CG y 轴向上，0 -> pi (clockwise: false) 为向上拱起半圆
        dome.addArc(
            center: pt(512, 564),
            radius: 220.0 * scale,
            startAngle: 0,
            endAngle: .pi,
            clockwise: false
        )
        let strokedDome = dome.copy(
            strokingWithWidth: 66.0 * scale,
            lineCap: .round,
            lineJoin: .round,
            miterLimit: 4
        )

        let upperMark = CGMutablePath()
        upperMark.addPath(strokedAntennae)
        upperMark.addPath(strokedDome)

        cg.saveGState()
        cg.addPath(upperMark)
        cg.clip()
        if let auroraGrad = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: 0x34D399).cgColor,
                nsColor(hex: 0x2DD4BF).cgColor,
                nsColor(hex: 0x38BDF8).cgColor,
                nsColor(hex: 0x60A5FA).cgColor,
            ] as CFArray,
            locations: [0.0, 0.32, 0.66, 1.0]
        ) {
            cg.drawLinearGradient(
                auroraGrad,
                start: pt(260, 300),
                end: pt(764, 710),
                options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
            )
        }
        cg.restoreGState()

        // 底部悬浮互联底座
        let dockBar = CGMutablePath()
        dockBar.move(to: pt(292, 686))
        dockBar.addLine(to: pt(732, 686))
        let strokedDockBar = dockBar.copy(
            strokingWithWidth: 62.0 * scale,
            lineCap: .round,
            lineJoin: .round,
            miterLimit: 4
        )

        cg.saveGState()
        cg.addPath(strokedDockBar)
        cg.clip()
        if let dockGrad = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: 0x2DD4BF).cgColor,
                nsColor(hex: 0x38BDF8).cgColor,
                nsColor(hex: 0x60A5FA).cgColor,
            ] as CFArray,
            locations: [0.0, 0.50, 1.0]
        ) {
            cg.drawLinearGradient(
                dockGrad,
                start: pt(272, 686),
                end: pt(752, 686),
                options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
            )
        }
        cg.restoreGState()

        cg.endTransparencyLayer()
        cg.restoreGState()

        // 4. 双星光眼（径向柔光 + 冰白/薄荷核心）
        drawEye(in: cg, center: pt(432, 494), scale: scale, glowInnerHex: 0xCCFBF1, glowOuterHex: 0x2DD4BF, coreHex: 0xCCFBF1, colorSpace: colorSpace)
        drawEye(in: cg, center: pt(592, 494), scale: scale, glowInnerHex: 0xE0F2FE, glowOuterHex: 0x38BDF8, coreHex: 0xE0F2FE, colorSpace: colorSpace)

        NSGraphicsContext.restoreGraphicsState()
        return rep
    }

    private static func drawEye(
        in cg: CGContext,
        center: CGPoint,
        scale: CGFloat,
        glowInnerHex: UInt32,
        glowOuterHex: UInt32,
        coreHex: UInt32,
        colorSpace: CGColorSpace
    ) {
        if let eyeGlow = CGGradient(
            colorsSpace: colorSpace,
            colors: [
                nsColor(hex: glowInnerHex, alpha: 0.68).cgColor,
                nsColor(hex: glowOuterHex, alpha: 0.0).cgColor,
            ] as CFArray,
            locations: [0.0, 1.0]
        ) {
            cg.drawRadialGradient(
                eyeGlow,
                startCenter: center,
                startRadius: 0,
                endCenter: center,
                endRadius: 46.0 * scale,
                options: []
            )
        }
        let r = 27.0 * scale
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        cg.setFillColor(nsColor(hex: coreHex).cgColor)
        cg.fillEllipse(in: rect)
    }

    private static func nsColor(hex: UInt32, alpha: CGFloat = 1.0) -> NSColor {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        return NSColor(srgbRed: r, green: g, blue: b, alpha: alpha)
    }
}

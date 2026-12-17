package com.tzerone.tzphotoedit.filters

/**
 * Integrated from filters/domain/model/enums/ (BlurEdgeMode, TransferFunc, FadeSide, MirrorSide, ColorMapType).
 * Preserves full enum definitions without altering host filter categories or type identities.
 */
enum class BlurEdgeMode(val shaderMode: Int) {
    Clamp(0),
    Wrap(1),
    Reflect(2),
    Reflect101(3)
}

enum class TransferFunc(val shaderMode: Int) {
    SRGB(0),
    REC709(1),
    GAMMA2P2(2),
    GAMMA2P8(3)
}

enum class FadeSide {
    Start,
    End,
    Top,
    Bottom
}

enum class MirrorSide {
    LeftToRight,
    RightToLeft,
    TopToBottom,
    BottomToTop
}

enum class ColorMapType {
    AUTUMN,
    BONE,
    JET,
    WINTER,
    RAINBOW,
    OCEAN,
    SUMMER,
    SPRING,
    COOL,
    HSV,
    PINK,
    HOT,
    PARULA,
    MAGMA,
    INFERNO,
    PLASMA,
    VIRIDIS,
    CIVIDIS,
    TWILIGHT,
    TWILIGHT_SHIFTED,
    TURBO,
    DEEPGREEN
}

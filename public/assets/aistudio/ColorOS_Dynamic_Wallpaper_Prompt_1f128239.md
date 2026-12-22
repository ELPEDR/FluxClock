# ColorOS Dynamic Wallpaper --- Android Native App

You are a senior Android developer, UI/UX designer, and motion graphics
engineer.

Your task is to design and develop a complete native Android application
inspired by the wallpaper customization experience of OPPO ColorOS 17.

This is **not a web application**. Build a real Android application
using Kotlin and Jetpack Compose.

Prioritize functionality, visual quality, smooth animations, and a
polished native Android experience.

------------------------------------------------------------------------

## 1. Project concept

Create an application that provides an interactive wallpaper editor
inspired by the ColorOS 17 wallpaper customization interface.

The application will feature an animated typographic wallpaper using the
OPPO Big Clock font.

**Important:** I will provide the actual `OPPOBigClock.ttf` font file
later.

Do not permanently replace it with a generic font. Prepare the
architecture to import the original font when it becomes available.

The font is expected to support variable font axes. Inspect the actual
font metadata after I provide it instead of assuming which axes are
available.

The application should eventually reproduce the characteristic dynamic
typography animations of ColorOS 17.

## 2. Visual references

I will provide a screenshot of the ColorOS 17 wallpaper editor.

Use this screenshot as the primary visual reference for:

-   Overall composition.
-   Wallpaper preview.
-   Top navigation controls.
-   Screen selection switch.
-   Bottom customization carousel.
-   Spacing and proportions.
-   Visual hierarchy.

Do not blindly copy the screenshot. Reinterpret its design using modern
Material You principles while preserving the recognizable ColorOS
customization experience.

The final interface should feel like a polished Android application, not
a website or an AI-generated dashboard.

## 3. Design system --- Material You

Use **Material 3 / Material You** as the primary design foundation.

Design requirements:

-   Dynamic color support where appropriate.
-   Proper typography hierarchy.
-   Consistent spacing system.
-   Native Android interaction patterns.
-   Subtle tonal surfaces.
-   Carefully controlled corner radii.
-   Meaningful elevation.
-   Smooth transitions.
-   Responsive layouts.
-   Dark and light theme support.

Avoid excessive Material components when custom components provide a
more faithful experience.

The application should have its own visual identity.

### Strict design restrictions

I do not want:

-   Generic AI-generated UI.
-   Excessive gradients.
-   Random glassmorphism.
-   Excessive rounded cards.
-   Unnecessary floating panels.
-   Huge empty spaces.
-   Generic dashboard layouts.
-   Random decorative elements.
-   Excessive shadows.
-   Emoji replacing proper icons.
-   Inconsistent icon styles.
-   Unnecessary borders around every component.

Avoid the typical AI-generated application aesthetic.

Prioritize restraint, precision, consistency, and attention to detail.

## 4. Main editor screen

The editor is the most important part of the application.

Its composition should resemble the provided ColorOS 17 screenshot.

### Top bar

Create a horizontal toolbar containing:

-   **Left:** Cancel button.
-   **Center:** Segmented screen selector with Home Screen and Lock
    Screen.
-   **Right:** Apply button.

The segmented selector should have a polished Material You-inspired
appearance.

Changing the selected screen should update the preview.

### Central preview

Display a realistic smartphone wallpaper preview.

The preview must be the main visual element.

Requirements:

-   Accurate smartphone proportions.
-   Rounded display corners.
-   Real-time wallpaper rendering.
-   Animated typography.
-   Realistic icon and wallpaper composition.
-   Smooth preview transitions.

The preview must update immediately when customization settings change.

Avoid using a static screenshot as the actual wallpaper preview. Render
the actual wallpaper implementation.

### Bottom customization carousel

Create a horizontally scrollable customization carousel.

Initial categories:

1.  Match Lock Screen
2.  Wallpaper
3.  Effects
4.  System Colours
5.  Typography

Each category must have:

-   A recognizable icon.
-   A concise label.
-   A selected state.
-   Appropriate visual feedback.

The carousel should resemble the reference screenshot.

When selecting a category, its corresponding editing interface should
become available.

## 5. Wallpaper editing

Implement a functional wallpaper selection and editing system.

Features:

-   Select a wallpaper.
-   Import an image from Android storage.
-   Change wallpaper background.
-   Preview changes immediately.
-   Preserve wallpaper aspect ratio.
-   Support different screen resolutions.
-   Save customization settings.

Wallpaper changes must not reset typography settings.

## 6. Typography engine

This is one of the most important technical components.

Prepare a dedicated variable typography engine.

The application will eventually use:

`OPPOBigClock.ttf`

Expected functionality:

-   Variable font support.
-   Weight axis manipulation.
-   Height axis manipulation, if supported by the actual font.
-   Font size.
-   Letter spacing.
-   Horizontal and vertical positioning.
-   Smooth interpolation between variable font values.

**Important:**

Do not simulate variable font changes using ordinary scale
transformations when actual font variation axes are available.

Inspect the font's OpenType variation tables when the file is provided.

Do not assume that an axis named `HGHT` exists until verified.

The rendering system must support smooth transitions between different
typography configurations.

## 7. Animation system

Create a dedicated animation engine.

The goal is to reproduce the dynamic typographic behavior of ColorOS 17.

Animations should include:

-   Smooth font variation transitions.
-   Weight interpolation.
-   Height interpolation.
-   Position transitions.
-   Clock updates.
-   Screen preview transitions.

Use appropriate Android animation APIs.

Animations should feel natural, controlled, and fluid.

Avoid excessive bouncing, overshooting, and exaggerated motion.

The animation system should be independent from the editor interface.

## 8. Live Wallpaper engine

Implement a genuine Android Live Wallpaper using `WallpaperService`.

Requirements:

-   Continuous wallpaper rendering.
-   Proper lifecycle management.
-   Efficient rendering.
-   Battery-conscious animation.
-   Support for different screen dimensions.
-   No unnecessary background processing.
-   Correct handling of visibility changes.
-   Persistent customization settings.

The wallpaper must continue working after the editor is closed.

The Apply button should open the native Android wallpaper application
flow.

Allow the user to apply the wallpaper to the destinations supported by
Android.

Do not pretend that a custom application can freely replace every native
lock-screen element.

Clearly distinguish between what Android allows and what would require
OEM-level integration.

## 9. Effects and system colours

Prepare dedicated customization sections.

### Effects

-   Background blur.
-   Brightness.
-   Contrast.
-   Optional visual effects.

### System Colours

-   Material You-inspired color selection.
-   Dynamic palette preview.
-   Background and typography color coordination.

These settings should be functional, not decorative buttons.

## 10. Architecture

Use:

-   Kotlin.
-   Jetpack Compose.
-   Material 3.
-   Android `WallpaperService`.
-   Android Canvas or an appropriate optimized rendering solution.
-   Android font variation APIs where supported.
-   DataStore for persistent settings.

Separate the project into logical components:

1.  `MainActivity`
2.  `WallpaperEditor`
3.  `WallpaperPreview`
4.  `WallpaperService`
5.  `WallpaperRenderer`
6.  `TypographyEngine`
7.  `AnimationController`
8.  `WallpaperSettings`
9.  `ThemeSystem`

Keep the rendering engine independent from the UI.

Use clean architecture where it provides practical benefits. Avoid
unnecessary abstractions.

## 11. Development requirements

Do not generate a fake prototype.

Implement actual functionality progressively.

### Phase 1 --- Foundation and editor

-   Native Android project.
-   Material You design system.
-   Main editor interface.
-   Screen selector.
-   Customization carousel.
-   Functional preview.

### Phase 2 --- Wallpaper and typography

-   Wallpaper import.
-   Wallpaper editing.
-   Typography engine.
-   Font integration architecture.

### Phase 3 --- Variable font and animation

-   Variable font implementation.
-   Dynamic typography animations.
-   Animation controls.

### Phase 4 --- Live Wallpaper

-   Android Live Wallpaper Service.
-   Native wallpaper application.
-   Persistent settings.
-   Performance optimization.

### Phase 5 --- Refinement and delivery

-   Final visual refinement.
-   Testing.
-   Bug fixing.
-   APK generation.

Do not skip phases by replacing functionality with mockups.

If a feature cannot be implemented immediately, create a clear interface
and document the missing implementation.

## 12. Final expectation

I want a visually polished, functional Android application.

The application should feel like a native Android customization tool
inspired by ColorOS 17.

**Material You is the main design foundation.**

**ColorOS 17 is the inspiration for the wallpaper editor experience and
dynamic typography.**

The OPPO Big Clock font will be provided separately.

The final result must prioritize:

1.  Visual quality.
2.  Functional implementation.
3.  Smooth animations.
4.  Native Android integration.
5.  Maintainable architecture.
6.  Performance and battery efficiency.

Do not sacrifice functionality for visual appearance.

Do not sacrifice visual quality for unnecessary technical complexity.

Build the actual application, not just a concept or screenshot.

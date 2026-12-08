package com.wangzan101.mika.a11y

import com.ombhrum.fabushi.phonecontrol.PhoneAccessibilityService

/**
 * Manifest-stability shim preserving the exact Android AccessibilityService component name
 * (`com.wangzan101.mika.a11y.MikaAccessibilityService`) so existing v2.8.x installs keep
 * their granted Accessibility permission seamlessly across v3.0.0 upgrades.
 */
class MikaAccessibilityService : PhoneAccessibilityService()

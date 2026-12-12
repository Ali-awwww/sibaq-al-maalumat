package com.sibaqalmaalumat.app

import androidx.activity.ComponentActivity

/**
 * Blank host activity for screenshot tests only (never shipped).
 * MainActivity sets its own content, so the compose rule cannot use it;
 * this empty activity lets the rule setContent freely.
 */
class ScreenshotHostActivity : ComponentActivity()

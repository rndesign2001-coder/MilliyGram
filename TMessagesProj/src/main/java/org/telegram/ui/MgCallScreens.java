/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

/**
 * Whether a group call or a stream screen was ever opened in this process. LaunchActivity.onStart() asks this first: a
 * look at GroupCallActivity.groupCallInstance itself loads that large class, on slow phones a visible part of the start.
 */
final class MgCallScreens {

    static volatile boolean groupCallOpened;
    static volatile boolean streamOpened;

    private MgCallScreens() {
    }
}

/*
 * Copyright (C) 2012 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.yeshua.rhemacadence.keyboard.KeyVibrationLevel;

import helium314.keyboard.event.HapticEvent;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.latin.common.Constants;
import helium314.keyboard.latin.settings.SettingsValues;

/**
 * This class gathers audio feedback and haptic feedback functions.
 * <p>
 * It offers a consistent and simple interface that allows LatinIME to forget about the
 * complexity of settings and the like.
 */
public final class AudioAndHapticFeedbackManager {
    private AudioManager mAudioManager;
    private Vibrator mVibrator;

    private SettingsValues mSettingsValues;
    private boolean mSoundOn;
    private boolean mDoNotDisturb;

    private static final AudioAndHapticFeedbackManager sInstance =
            new AudioAndHapticFeedbackManager();

    public static AudioAndHapticFeedbackManager getInstance() {
        return sInstance;
    }

    private AudioAndHapticFeedbackManager() {
        // Intentional empty constructor for singleton.
    }

    public static void init(final Context context) {
        sInstance.initInternal(context);
    }

    private void initInternal(final Context context) {
        mAudioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        mVibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    public void performHapticAndAudioFeedback(
        final int code,
        final View viewToPerformHapticFeedbackOn,
        final HapticEvent hapticEvent
    ) {
        performHapticFeedback(viewToPerformHapticFeedbackOn, hapticEvent);
        performAudioFeedback(code, hapticEvent);
    }

    public boolean hasVibrator() {
        return mVibrator != null && mVibrator.hasVibrator();
    }

    public void vibrate(final long milliseconds) {
        vibrateOneShot(mVibrator, milliseconds, VibrationEffect.DEFAULT_AMPLITUDE);
    }

    public static void vibrateOneShot(
            @Nullable final Vibrator vibrator,
            final long durationMs,
            final int amplitude
    ) {
        if (vibrator == null || durationMs <= 0L) {
            return;
        }
        try {
            if (!vibrator.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                final int resolvedAmplitude;
                boolean supportsAmplitude = false;
                try {
                    supportsAmplitude = vibrator.hasAmplitudeControl();
                } catch (final Throwable ignored) {
                    supportsAmplitude = false;
                }
                if (supportsAmplitude && amplitude > 0) {
                    resolvedAmplitude = Math.max(1, Math.min(255, amplitude));
                } else {
                    resolvedAmplitude = VibrationEffect.DEFAULT_AMPLITUDE;
                }
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, resolvedAmplitude));
            } else {
                @SuppressWarnings("deprecation")
                final long legacyDuration = durationMs;
                vibrator.vibrate(legacyDuration);
            }
        } catch (final Throwable ignored) {
            // Safely ignore in restricted/test environments.
        }
    }

    public void previewVibrationLevel(
            @NonNull final Context context,
            @NonNull final KeyVibrationLevel level
    ) {
        if (level == KeyVibrationLevel.OFF) {
            return;
        }
        Vibrator vibrator = mVibrator;
        if (vibrator == null) {
            try {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            } catch (final Throwable ignored) {
                vibrator = null;
            }
        }
        vibrateOneShot(vibrator, level.getKeyPressDurationMs(), level.getKeyPressAmplitude());
    }

    private boolean reevaluateIfSoundIsOn() {
        if (mSettingsValues == null || !mSettingsValues.mSoundOn || mAudioManager == null || mDoNotDisturb) {
            return false;
        }
        return mAudioManager.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
    }

    public void performAudioFeedback(final int code, final HapticEvent hapticEvent) {
        // if mAudioManager is null, we can't play a sound anyway, so return
        if (mAudioManager == null || mSettingsValues == null) {
            return;
        }
        if (!mSoundOn) {
            return;
        }
        if (hapticEvent != HapticEvent.KEY_PRESS) {
            return;
        }
        final int sound = switch (code) {
            case KeyCode.DELETE -> AudioManager.FX_KEYPRESS_DELETE;
            case Constants.CODE_ENTER -> AudioManager.FX_KEYPRESS_RETURN;
            case Constants.CODE_SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR;
            default -> AudioManager.FX_KEYPRESS_STANDARD;
        };
        mAudioManager.playSoundEffect(sound, mSettingsValues.mKeypressSoundVolume);
    }

    public void performHapticFeedback(final View viewToPerformHapticFeedbackOn, final HapticEvent hapticEvent) {
        if (mSettingsValues == null) {
            return;
        }
        final KeyVibrationLevel level = mSettingsValues.mKeyVibrationLevel;
        if (level == null || level == KeyVibrationLevel.OFF || !mSettingsValues.mVibrateOn
                || (mDoNotDisturb && !mSettingsValues.mVibrateInDndMode)) {
            return;
        }
        if (hapticEvent == null || hapticEvent == HapticEvent.NO_HAPTICS) {
            // Avoid surprises with the handling of HapticFeedbackConstants.NO_HAPTICS
            return;
        }
        if (hapticEvent.allowCustomDuration && mSettingsValues.mKeypressVibrationDuration >= 0) {
            vibrateOneShot(mVibrator, mSettingsValues.mKeypressVibrationDuration, VibrationEffect.DEFAULT_AMPLITUDE);
            return;
        }
        final long durationMs;
        final int amplitude;
        switch (hapticEvent) {
            case KEY_LONG_PRESS -> {
                durationMs = level.getLongPressDurationMs();
                amplitude = level.getLongPressAmplitude();
            }
            case GESTURE_MOVE, KEY_REPEAT -> {
                durationMs = level.getGestureDurationMs();
                amplitude = level.getGestureAmplitude();
            }
            case KEY_PRESS -> {
                durationMs = level.getKeyPressDurationMs();
                amplitude = level.getKeyPressAmplitude();
            }
            default -> {
                return;
            }
        }
        if (hasVibrator()) {
            vibrateOneShot(mVibrator, durationMs, amplitude);
            return;
        }
        // Fallback to View haptic feedback only when no Vibrator service is present.
        if (viewToPerformHapticFeedbackOn != null) {
            @SuppressWarnings("deprecation")
            final int flags = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
                    | HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING;
            try {
                viewToPerformHapticFeedbackOn.performHapticFeedback(hapticEvent.feedbackConstant, flags);
            } catch (final Throwable ignored) {
                // Safely ignore in restricted/test environments.
            }
        }
    }

    public void onSettingsChanged(final SettingsValues settingsValues) {
        mSettingsValues = settingsValues;
        mSoundOn = reevaluateIfSoundIsOn();
    }

    public void onRingerModeChanged(boolean doNotDisturb) {
        mDoNotDisturb = doNotDisturb;
        mSoundOn = reevaluateIfSoundIsOn();
    }
}

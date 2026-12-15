package wallet.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.SoundEffectConstants;
import android.widget.Spinner;

/**
 * Spinner that uses Android's standard click sound when its dropdown is opened.
 *
 * A Spinner opens its popup from performClick(), but normally has no OnClickListener;
 * consequently the base View click-listener path may not emit the usual click effect.
 * This keeps the native Spinner behavior and asks the framework to play its standard
 * CLICK effect only for that popup-opening gesture. Android's touch-sound setting and
 * the View's soundEffectsEnabled flag remain authoritative.
 */
public final class SystemClickSpinner extends Spinner {

    public SystemClickSpinner(Context context) {
        super(context);
    }

    public SystemClickSpinner(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SystemClickSpinner(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public boolean performClick() {
        if (isEnabled() && isSoundEffectsEnabled() && !hasOnClickListeners()) {
            playSoundEffect(SoundEffectConstants.CLICK);
        }
        return super.performClick();
    }
}

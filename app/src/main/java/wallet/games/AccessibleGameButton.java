package wallet.games;

import android.content.Context;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatButton;

/** Button that explicitly exposes click semantics for the press-and-hold game control. */
public final class AccessibleGameButton extends AppCompatButton {
    public AccessibleGameButton(Context context) {
        super(context);
    }

    public AccessibleGameButton(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AccessibleGameButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}

package wallet.games;

import android.content.Context;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatButton;

/** Accessible action control that also supports the game's press-and-hold boost gesture. */
public final class HoldActionButton extends AppCompatButton {
    public HoldActionButton(Context context) {
        super(context);
    }

    public HoldActionButton(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public HoldActionButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}

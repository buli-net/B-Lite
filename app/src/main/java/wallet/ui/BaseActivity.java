package wallet.ui;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import wallet.forwarding.ForwardingTransactionDetailActivity;
import wallet.main.MainActivity;
import wallet.main.R;
import wallet.request.RequestCoinsActivity;
import wallet.send.CoinControlActivity;
import wallet.send.SendActivity;
import wallet.settings.AppUpdateChecker;
import wallet.transaction.TransactionDetailActivity;

/** Shared base behavior for system-bar insets and theme-aware selectable buttons. */
public abstract class BaseActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AppUpdateChecker.registerForegroundTracking(getApplication());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            AppUpdateChecker.showPendingAutomaticUpdate(this);
        }
    }

    /** Applies the shared AppCompat DayNight styling used by selectable buttons. */
    protected final void applyChoiceButtonState(Button button, boolean selected) {
        if (button == null) return;

        button.setSelected(selected);
        button.setActivated(selected);
        if (selected) {
            button.setBackgroundTintList(resolveThemeColorStateList(
                    androidx.appcompat.R.attr.colorAccent));
            button.setTextColor(resolveThemeColorStateList(
                    android.R.attr.textColorPrimaryInverse));
        } else {
            button.setBackgroundTintList(resolveThemeColorStateList(
                    androidx.appcompat.R.attr.colorButtonNormal));
            button.setTextColor(resolveThemeColorStateList(
                    android.R.attr.textColorPrimary));
        }
    }

    private ColorStateList resolveThemeColorStateList(int attribute) {
        TypedValue value = new TypedValue();
        if (!getTheme().resolveAttribute(attribute, value, true)) {
            throw new IllegalStateException("required_theme_color_attribute_missing_" + attribute);
        }
        if (value.resourceId != 0) {
            ColorStateList colors = androidx.appcompat.content.res.AppCompatResources
                    .getColorStateList(this, value.resourceId);
            if (colors != null) return colors;
        }
        return ColorStateList.valueOf(value.data);
    }

    @Override
    protected void onPostCreate(Bundle state) {
        super.onPostCreate(state);
        applySystemBarInsets();
        TextViewUtils.configureLongValueViews(findViewById(android.R.id.content));
        refreshLandscapeWalletNavigation();
    }

    /** Updates the optional Bitcoin Core-style tab row used only by landscape wallet screens. */
    protected final void refreshLandscapeWalletNavigation() {
        if (getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_LANDSCAPE) {
            return;
        }
        int selectedId = View.NO_ID;
        if (this instanceof MainActivity) {
            selectedId = getIntent() != null
                    && getIntent().getBooleanExtra(MainActivity.EXTRA_SHOW_TRANSACTIONS, false)
                    ? R.id.landscapeNavTransactions : R.id.landscapeNavOverview;
        } else if (this instanceof SendActivity || this instanceof CoinControlActivity) {
            selectedId = R.id.landscapeNavSend;
        } else if (this instanceof RequestCoinsActivity) {
            selectedId = R.id.landscapeNavReceive;
        } else if (this instanceof TransactionDetailActivity
                || this instanceof ForwardingTransactionDetailActivity) {
            selectedId = R.id.landscapeNavTransactions;
        }

        int[] ids = {
                R.id.landscapeNavOverview,
                R.id.landscapeNavSend,
                R.id.landscapeNavReceive,
                R.id.landscapeNavTransactions
        };
        for (int id : ids) {
            TextView tab = findViewById(id);
            if (tab == null) continue;
            boolean selected = id == selectedId;
            tab.setSelected(selected);
            tab.setTypeface(tab.getTypeface(), selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    /** Click handler referenced by the landscape navigation XML. */
    public final void onLandscapeWalletNavigationClick(View view) {
        if (view == null) return;
        int id = view.getId();
        if (id == R.id.landscapeNavOverview) {
            if (this instanceof MainActivity) {
                ((MainActivity) this).showOverviewFromNavigation();
                getIntent().removeExtra(MainActivity.EXTRA_SHOW_TRANSACTIONS);
                refreshLandscapeWalletNavigation();
                return;
            }
            openLandscapeWalletDestination(MainActivity.class, false);
        } else if (id == R.id.landscapeNavSend) {
            openLandscapeWalletDestination(SendActivity.class, false);
        } else if (id == R.id.landscapeNavReceive) {
            openLandscapeWalletDestination(RequestCoinsActivity.class, false);
        } else if (id == R.id.landscapeNavTransactions) {
            if (this instanceof MainActivity) {
                ((MainActivity) this).showTransactionsFromNavigation();
                getIntent().putExtra(MainActivity.EXTRA_SHOW_TRANSACTIONS, true);
                refreshLandscapeWalletNavigation();
                return;
            }
            openLandscapeWalletDestination(MainActivity.class, true);
        }
    }

    private void openLandscapeWalletDestination(Class<?> destination, boolean showTransactions) {
        if (destination.isInstance(this)) return;
        Intent intent = new Intent(this, destination);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (showTransactions) {
            intent.putExtra(MainActivity.EXTRA_SHOW_TRANSACTIONS, true);
        }
        startActivity(intent);
    }

    private void applySystemBarInsets() {
        if (Build.VERSION.SDK_INT < 35) {
            return;
        }

        final View content = findViewById(android.R.id.content);
        if (content == null) {
            return;
        }

        final int baseLeft = content.getPaddingLeft();
        final int baseTop = content.getPaddingTop();
        final int baseRight = content.getPaddingRight();
        final int baseBottom = content.getPaddingBottom();

        content.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;

            if (Build.VERSION.SDK_INT >= 30) {
                Insets systemBars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = systemBars.left;
                top = systemBars.top;
                right = systemBars.right;
                bottom = systemBars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }

            view.setPadding(
                    baseLeft + left,
                    baseTop + top,
                    baseRight + right,
                    baseBottom + bottom);
            return insets;
        });
        content.requestApplyInsets();
    }
}

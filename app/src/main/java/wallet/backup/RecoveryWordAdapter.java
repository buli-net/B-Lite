package wallet.backup;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import wallet.main.R;

/** Displays a recovery phrase as individually numbered words. */
public final class RecoveryWordAdapter extends RecyclerView.Adapter<RecoveryWordAdapter.WordViewHolder> {
    private final List<String> words;

    public RecoveryWordAdapter(List<String> words) {
        this.words = new ArrayList<>(words);
    }

    @NonNull
    @Override
    public WordViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_recovery_word, parent, false);
        return new WordViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull WordViewHolder holder, int position) {
        holder.number.setText(String.valueOf(position + 1));
        holder.word.setText(words.get(position));
    }

    @Override
    public int getItemCount() {
        return words.size();
    }

    static final class WordViewHolder extends RecyclerView.ViewHolder {
        final TextView number;
        final TextView word;

        WordViewHolder(@NonNull View itemView) {
            super(itemView);
            number = itemView.findViewById(R.id.recoveryWordNumber);
            word = itemView.findViewById(R.id.recoveryWordValue);
        }
    }
}

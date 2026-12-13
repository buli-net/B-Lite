package wallet.classicgames;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import wallet.main.R;

import java.util.List;

/** RecyclerView adapter for the built-in handheld game catalogue. */
public final class ClassicGameCatalogAdapter extends RecyclerView.Adapter<ClassicGameCatalogAdapter.GameHolder> {
    public interface OnGameSelectedListener {
        void onGameSelected(ClassicGameInfo game);
    }

    private final List<ClassicGameInfo> games;
    private final OnGameSelectedListener listener;

    public ClassicGameCatalogAdapter(List<ClassicGameInfo> games, OnGameSelectedListener listener) {
        this.games = games;
        this.listener = listener;
    }

    @NonNull
    @Override
    public GameHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_classic_game, parent, false);
        return new GameHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull GameHolder holder, int position) {
        ClassicGameInfo game = games.get(position);
        holder.number.setText(String.format(java.util.Locale.getDefault(), "%02d", game.number));
        holder.title.setText(game.titleRes);
        holder.description.setText(game.descriptionRes);
        holder.category.setText(game.categoryRes);
        holder.itemView.setOnClickListener(view -> listener.onGameSelected(game));
    }

    @Override public int getItemCount() { return games.size(); }

    static final class GameHolder extends RecyclerView.ViewHolder {
        final TextView number;
        final TextView title;
        final TextView description;
        final TextView category;

        GameHolder(@NonNull View itemView) {
            super(itemView);
            number = itemView.findViewById(R.id.classicGameNumber);
            title = itemView.findViewById(R.id.classicGameTitle);
            description = itemView.findViewById(R.id.classicGameDescription);
            category = itemView.findViewById(R.id.classicGameCategory);
        }
    }
}

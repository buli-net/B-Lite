package wallet.transaction;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import wallet.contacts.AddressBookStore;
import wallet.main.R;
import wallet.util.MoneyFormatter;
import wallet.model.TransactionItem;

/** Binds transaction rows to the wallet transaction list. */
public final class TransactionAdapter extends RecyclerView.Adapter<TransactionAdapter.Holder> {

    private final List<TransactionItem> items;
    private List<TransactionItem> previousItems;

    public TransactionAdapter(List<TransactionItem> items) {
        this.items = items;
        this.previousItems = new ArrayList<>(items);
    }

    public void refreshItems() {
        List<TransactionItem> oldItems = previousItems;
        List<TransactionItem> newItems = new ArrayList<>(items);
        DiffUtil.DiffResult changes = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldItems.size();
            }

            @Override
            public int getNewListSize() {
                return newItems.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                TransactionItem oldItem = oldItems.get(oldPosition);
                TransactionItem newItem = newItems.get(newPosition);
                return oldItem.txid != null && newItem.txid != null
                        ? oldItem.txid.equals(newItem.txid) : oldItem == newItem;
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                TransactionItem oldItem = oldItems.get(oldPosition);
                TransactionItem newItem = newItems.get(newPosition);
                return Objects.equals(oldItem.type, newItem.type)
                        && Objects.equals(oldItem.amount, newItem.amount)
                        && Objects.equals(oldItem.rawAmount, newItem.rawAmount)
                        && Objects.equals(oldItem.time, newItem.time)
                        && Objects.equals(oldItem.confirmations, newItem.confirmations)
                        && Objects.equals(oldItem.txid, newItem.txid)
                        && Objects.equals(oldItem.counterparty, newItem.counterparty)
                        && Objects.equals(oldItem.peers, newItem.peers)
                        && Objects.equals(oldItem.state, newItem.state)
                        && oldItem.timestampMillis == newItem.timestampMillis
                        && oldItem.dead == newItem.dead;
            }
        });
        previousItems = newItems;
        changes.dispatchUpdatesTo(this);
    }

    public void refreshDisplay() {
        if (!items.isEmpty()) notifyItemRangeChanged(0, items.size());
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_transaction, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(Holder holder, int position) {
        TransactionItem item = items.get(position);
        holder.type.setText(item.type);
        String formattedAmount = item.rawAmount == null ? item.amount
                : (item.rawAmount.isPositive() ? "+" : "")
                + MoneyFormatter.format(vContext(holder), item.rawAmount);
        holder.amount.setText(formattedAmount);
        holder.time.setText(item.time);
        holder.confirmations.setText(item.confirmations);
        String label = item.counterparty == null ? "" : item.counterparty.trim();
        if (!TextUtils.isEmpty(label)) {
            for (AddressBookStore.Entry entry : AddressBookStore.load(vContext(holder))) {
                if (entry.address.equals(label)) {
                    label = entry.name + " · " + label;
                    break;
                }
            }
        }
        holder.counterparty.setText(label);
        holder.counterparty.setVisibility(TextUtils.isEmpty(label) ? View.GONE : View.VISIBLE);
        holder.txid.setText(item.txid == null ? vContext(holder).getString(R.string.sync_placeholder) : item.txid);
        holder.itemView.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(v.getContext(), TransactionDetailActivity.class);
            intent.putExtra(TransactionDetailActivity.EXTRA_TXID, item.txid);
            v.getContext().startActivity(intent);
        });
        holder.peers.setText(item.peers);
        holder.state.setText(item.state);
    }

    private android.content.Context vContext(Holder holder) {
        return holder.itemView.getContext();
    }


    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView type;
        final TextView amount;
        final TextView time;
        final TextView confirmations;
        final TextView txid;
        final TextView counterparty;
        final TextView peers;
        final TextView state;

        Holder(View view) {
            super(view);
            type = view.findViewById(R.id.tvTxType);
            amount = view.findViewById(R.id.tvTxAmount);
            time = view.findViewById(R.id.tvTxTime);
            confirmations = view.findViewById(R.id.tvTxConf);
            txid = view.findViewById(R.id.tvTxId);
            counterparty = view.findViewById(R.id.tvTxCounterparty);
            peers = view.findViewById(R.id.tvTxPeers);
            state = view.findViewById(R.id.tvTxState);
        }
    }
}

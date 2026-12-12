
package com.xiaoling.pro;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public class SongAdapter extends RecyclerView.Adapter<SongAdapter.VH> {
    public interface OnClick { void onClick(Song song); }
    private List<Song> list;
    private OnClick listener;

    public SongAdapter(List<Song> list, OnClick listener) {
        this.list = list; this.listener = listener;
    }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_song, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Song s = list.get(position);
        h.tvIndex.setText(String.valueOf(position + 1));
        h.tvName.setText(s.name);
        h.tvSinger.setText(s.singer);
        h.itemView.setOnClickListener(v -> listener.onClick(s));
    }

    @Override public int getItemCount() { return list.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView tvIndex, tvName, tvSinger;
        VH(@NonNull View v) {
            super(v);
            tvIndex = v.findViewById(R.id.tvIndex);
            tvName = v.findViewById(R.id.tvName);
            tvSinger = v.findViewById(R.id.tvSinger);
        }
    }
}

package com.example.devbox;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.example.devbox.db.Project;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;

import java.util.ArrayList;

public class PublicProjectsFragment extends Fragment {

    private FirebaseFirestore db;
    private FirebaseAuth mauth;
    private RecyclerView rvProjects;
    private PublicProjectsAdapter adapter;
    private ImageView btnBack;
    private TextInputEditText etSearch;
    private ArrayList<Project> projects = new ArrayList<>();

    public PublicProjectsFragment() {
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_public_projects, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        rvProjects = view.findViewById(R.id.rvProjects);
        btnBack = view.findViewById(R.id.btnBack);
        etSearch = view.findViewById(R.id.etSearchbox);

        rvProjects.setLayoutManager(new LinearLayoutManager(requireContext()));

        mauth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        // ייבוא הפרויקטים של המשתמש לרשימה והצגה שלה
        adapter = new PublicProjectsAdapter(projects);
        rvProjects.setAdapter(adapter);
        Log.d("IMPORTANT", "before update list");

        if (mauth.getCurrentUser() != null) {
            db.collection("projects")
                    .whereEqualTo("public", true)
                    .get()
                    .addOnSuccessListener(queryDocumentSnapshots -> {
                        if (!isAdded()) return;

                        projects.clear();
                        projects.addAll(queryDocumentSnapshots.toObjects(Project.class));
                        adapter.updateList(projects);

                        // חיפוש בזמן הטעינה שיעבוד
                        String currentQuery = etSearch.getText() != null ? etSearch.getText().toString() : "";
                        filterProjects(currentQuery);
                    });
        }

        // החזרת כפתור החזרה עם requireContext()
        btnBack.setOnClickListener(v -> startActivity(new Intent(requireContext(), MainActivity.class)));

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {}

            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {}

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                filterProjects(charSequence.toString());
            }
        });
    }

    private void filterProjects(String currentQuery) {
        String newQuery = currentQuery.trim();
        ArrayList<Project> filteredList = new ArrayList<>();

        if (newQuery.isEmpty()) {
            filteredList.addAll(projects);
        } else {
            for (Project project : projects) {
                String title = project.getTitle();
                if (title != null && title.contains(newQuery)) {
                    filteredList.add(project);
                }
            }
        }
        adapter.updateList(filteredList);
    }


    private class PublicProjectsAdapter extends RecyclerView.Adapter<PublicProjectsAdapter.PublicProjectViewHolder> {

        private ArrayList<Project> projectsList;

        // פלטת צבעים עשירה עם ניגודיות טובה לטקסט לבן
        private final String[] AVATAR_COLORS = {
                "#D32F2F", // אדום
                "#C2185B", // ורוד עמוק
                "#7B1FA2", // סגול
                "#512DA8", // אינדיגו כהה
                "#303F9F", // כחול אינדיגו
                "#1976D2", // כחול
                "#0097A7", // טורקיז כהה
                "#00796B", // ירוק-טורקיז
                "#388E3C", // ירוק
                "#F57C00", // כתום
                "#E64A19", // כתום-אדום
                "#5D4037"  // חום
        };

        public PublicProjectsAdapter(ArrayList<Project> projectsList) {
            this.projectsList = projectsList;
            sortProjects();
        }

        private void sortProjects() {
            if (this.projectsList != null) {
                this.projectsList.sort((p1, p2) -> Long.compare(
                        Math.max(p2.getUpdatedAt(), p2.getCreatedAt()),
                        Math.max(p1.getUpdatedAt(), p1.getCreatedAt())
                ));
            }
        }

        @NonNull
        @Override
        public PublicProjectViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_public_project, parent, false);
            return new PublicProjectViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull PublicProjectViewHolder holder, int position) {
            Project project = projectsList.get(position);

            // שם ותיאור הפרויקט
            holder.tvProjectName.setText(project.getTitle());
            holder.tvProjectDescription.setText(project.getDescription());

            // פרטי היוצר והאווטאר
            String userName = project.getUserName();
            if (userName != null && !userName.trim().isEmpty()) {
                String cleanName = userName.trim();
                holder.tvCreatorName.setText(cleanName);
                holder.tvAvatarInitial.setText(cleanName.substring(0, 1).toUpperCase());

                // בחירת צבע קבוע לפי שם היוצר (שלא ישתנה בגלילה)
                int colorIndex = Math.abs(cleanName.hashCode()) % AVATAR_COLORS.length;
                holder.tvAvatarInitial.setBackgroundTintList(
                        ColorStateList.valueOf(Color.parseColor(AVATAR_COLORS[colorIndex]))
                );
            } else {
                holder.tvCreatorName.setText("משתמש אנונימי");
                holder.tvAvatarInitial.setText("?");
                holder.tvAvatarInitial.setBackgroundTintList(
                        ColorStateList.valueOf(Color.parseColor("#757575"))
                );
            }

            // בית ספר (מוסתר אם ריק)
            String school = project.getSchool();
            if (school != null && !school.trim().isEmpty()) {
                holder.tvCreatorSchool.setText(school.trim());
                holder.tvCreatorSchool.setVisibility(View.VISIBLE);
            } else {
                holder.tvCreatorSchool.setVisibility(View.GONE);
            }

            // הגדרת תמונות החיישנים לפי פורט 1 ופורט 2
            setSensorImage(holder.imgSensor1, project.getPort1Sensor(), 1);
            setSensorImage(holder.imgSensor2, project.getPort2Sensor(), 2);


            holder.itemView.setOnClickListener(v -> {
                String clickedProjectId = project.getId();
                Intent intent = new Intent(requireContext(), ProjectPageActivity.class);
                intent.putExtra("projectId", clickedProjectId);
                startActivity(intent);
            });
        }

        @Override
        public int getItemCount() {
            return projectsList != null ? projectsList.size() : 0;
        }

        public void updateList(ArrayList<Project> newProjectsList) {
            this.projectsList = newProjectsList;
            sortProjects();
            notifyDataSetChanged();
        }

        private void setSensorImage(ImageView imageView, String sensor, int port) {
            if (sensor == null || sensor.trim().isEmpty()) {
                imageView.setVisibility(View.GONE);
                return;
            }

            int drawableRes = 0;
            switch (sensor.toLowerCase().trim()) {
                case "led":
                    drawableRes = (port == 1) ? R.drawable.img_led_1 : R.drawable.img_led_2;
                    break;
                case "temphum":
                    drawableRes = (port == 1) ? R.drawable.img_temphum_1 : R.drawable.img_temphum_2;
                    break;
                case "button":
                    drawableRes = (port == 1) ? R.drawable.img_button_1 : R.drawable.img_button_2;
                    break;
                case "servo":
                    drawableRes = (port == 1) ? R.drawable.img_servo_1 : R.drawable.img_servo_2;
                    break;
            }

            if (drawableRes != 0) {
                imageView.setImageResource(drawableRes);
                imageView.setVisibility(View.VISIBLE);
            } else {
                imageView.setVisibility(View.GONE);
            }
        }

        class PublicProjectViewHolder extends RecyclerView.ViewHolder {
            TextView tvProjectName;
            TextView tvProjectDescription;
            TextView tvAvatarInitial;
            TextView tvCreatorName;
            TextView tvCreatorSchool;
            ImageView imgSensor1;
            ImageView imgSensor2;

            public PublicProjectViewHolder(@NonNull View itemView) {
                super(itemView);
                tvProjectName = itemView.findViewById(R.id.tvProjectName);
                tvProjectDescription = itemView.findViewById(R.id.tvProjectDescription);
                tvAvatarInitial = itemView.findViewById(R.id.tvAvatarInitial);
                tvCreatorName = itemView.findViewById(R.id.tvCreatorName);
                tvCreatorSchool = itemView.findViewById(R.id.tvCreatorSchool);
                imgSensor1 = itemView.findViewById(R.id.imgSensor1);
                imgSensor2 = itemView.findViewById(R.id.imgSensor2);
            }
        }
    }

}


package com.example.devbox;

import android.content.Intent;
import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.devbox.db.Project;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

public class ProjectPageActivity extends AppCompatActivity {

    private FirebaseFirestore db;
    private String currentId;
    private Project currentProject;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_project_page);
        db = FirebaseFirestore.getInstance();

        currentId = getIntent().getStringExtra("projectId");
        if (currentId == null) {
            finish();
        }

        db.collection("projects").whereEqualTo("id", currentId).get().addOnSuccessListener(new OnSuccessListener<QuerySnapshot>() {
            @Override
            public void onSuccess(QuerySnapshot queryDocumentSnapshots) {
                currentProject = (Project) queryDocumentSnapshots.toObjects(Project.class);
            }
        });
    }
}
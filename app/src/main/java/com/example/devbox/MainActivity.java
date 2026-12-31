package com.example.devbox;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.example.devbox.db.Student;
import com.example.devbox.ui.DepthButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;


public class MainActivity extends AppCompatActivity {

    private FirebaseAuth mAuth;
    private FirebaseFirestore db;
    private DepthButton btnLogout;
    private DepthButton btnNewProject;
    private DepthButton btnProjects;
    private DepthButton btnToConsole;
    private TextView tvFullname;
    private TextView tvSchool;
    private Button btNegev;


    private BottomSheetDialog dSettings;



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);


        btnLogout = findViewById(R.id.btnLogout);
        btnNewProject = findViewById(R.id.btnNew);
        btnProjects = findViewById(R.id.btnMyProjects);
        btnToConsole = findViewById(R.id.btnToConsole);
        tvFullname = findViewById(R.id.tvFullname);
        tvSchool = findViewById(R.id.tvSchool);

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        //מייבאים את המשתמש ושמים את הפרטים שלו בממשק
        String uid = mAuth.getCurrentUser().getUid();
        db.collection("users").document(uid).get().addOnSuccessListener(documentSnapshot -> {
            Student currentStudent = documentSnapshot.toObject(Student.class);
            tvFullname.setText(currentStudent.getFullName());
            tvSchool.setText(currentStudent.getSchool());
        });

        dSettings = new BottomSheetDialog(this);
        dSettings.setContentView(R.layout.dialog_qrscanner);
        dSettings.show();

        btnNewProject.setOnClickListener(v -> {
            startActivity(new Intent(MainActivity.this, EditorActivity.class));
        });
        btnProjects.setOnClickListener(view -> {
            startActivity(new Intent(MainActivity.this, ProjectsActivity.class));
        });
        btnToConsole.setOnClickListener(view -> {
            startActivity(new Intent(MainActivity.this, ConsoleActivity.class));
        });
        btnLogout.setOnClickListener(view -> logout());


    }

    @Override
    protected void onStart() {
        super.onStart();
        // בודק אם המשתמש שהגיע מחובר ואם לא משגר אותו למסך התחברות
        FirebaseUser currentUser = mAuth.getCurrentUser();
        if(currentUser == null) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
        }
    }

    private void logout() {
        mAuth.signOut();
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }


}

package com.example.devbox;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.devbox.db.Project;
import com.example.devbox.ui.DepthButton;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import org.json.JSONException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public class ProjectPageActivity extends AppCompatActivity {

    private FirebaseFirestore db;
    private FirebaseAuth mAuth;
    private String currentId;
    private Project currentProject;
    private TextView tvProjectName;
    private TextView tvName;
    private TextView tvSchool;
    private TextView tvAvatar;
    private TextView tvCreatedAt;
    private TextView tvDescription;
    private DepthButton btnDuplicate;
    private DepthButton btnUpload;
    private WebView webView;
    private String cCode;



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_project_page);
        db = FirebaseFirestore.getInstance();
        mAuth = FirebaseAuth.getInstance();
        webView = findViewById(R.id.wvPreview);
        tvCreatedAt = findViewById(R.id.tvCreatedAt);
        tvAvatar = findViewById(R.id.tvAvatar);
        tvSchool = findViewById(R.id.tvCreatorSchool);
        tvName = findViewById(R.id.tvCreatorName);
        tvProjectName = findViewById(R.id.tvProjectName);
        tvDescription = findViewById(R.id.tvDescription);
        btnDuplicate = findViewById(R.id.btnDuplicate);
        btnUpload = findViewById(R.id.btnUploadPublic);

        currentId = getIntent().getStringExtra("projectId"); //הגנה אם בטעות הגיעו לעמוד בלי פרויקט או שהפרויקט נמחק
        if (currentId == null) {
            finish();
        }

        //שליפת הפרויקט מהפיירבייס וטעינה שלו למסך
        db.collection("projects").whereEqualTo("id", currentId).get().addOnSuccessListener(new OnSuccessListener<QuerySnapshot>() {
            @Override
            public void onSuccess(QuerySnapshot queryDocumentSnapshots) {
                Log.e("LOAD", "BEFORE");
                currentProject = queryDocumentSnapshots.toObjects(Project.class).get(0);
                Log.e("LOAD", "AFTER");
                loadPreview(currentProject);
                loadValues(currentProject);
            }
        });

        btnDuplicate.setOnClickListener(v -> duplicateProject());

        btnUpload.setOnClickListener(v -> {
            String projectName = currentProject.getTitle();
            webView.evaluateJavascript("cGenerator.workspaceToCode(ws);", value -> {
                try {
                    cCode = (value != null && !value.equals("null")) ? new org.json.JSONTokener(value).nextValue().toString() : "";
                } catch (JSONException e) {
                    cCode = "";
                }
                Intent intent = new Intent(ProjectPageActivity.this, UploaderActivity.class);
                intent.putExtra("projectName", projectName);
                intent.putExtra("cCode", cCode);
                startActivity(intent);
            });
        });

    }

    private void loadValues(Project currentProject) {
        tvProjectName.setText(currentProject.getTitle());
        tvName.setText(currentProject.getUserName());
        tvSchool.setText(currentProject.getSchool());
        tvAvatar.setText(currentProject.getUserName().substring(0, 1));
        tvDescription.setText(currentProject.getDescription());

        String[] COLORS = {"#D32F2F", "#C2185B", "#7B1FA2", "#512DA8", "#303F9F", "#1976D2", "#0097A7", "#00796B", "#388E3C", "#F57C00", "#E64A19", "#5D4037"};
        String name = currentProject.getUserName();
        int index = Math.abs(name.hashCode()) % COLORS.length;
        tvAvatar.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor(COLORS[index])));

        long createdAtMillis = currentProject.getCreatedAt();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy"); //בחירה של פורמט התאריך שאני רוצה להמיר אליו
        String createdAt = Instant.ofEpochMilli(createdAtMillis).atZone(ZoneId.systemDefault()).format(formatter);
        tvCreatedAt.setText("נוצר ב" + createdAt);
    }

    private void loadPreview(Project currentProject) {
        String blocklyJson = currentProject.getBlocksData();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                webView.evaluateJavascript("loadBlocks(" + blocklyJson + ");", null);
            }
        });
        webView.loadUrl("file:///android_asset/preview.html");
    }

    private void duplicateProject() {

        Toast.makeText(this, "מעתיק פרויקט...", Toast.LENGTH_LONG).show();

        DocumentReference ref = db.collection("projects").document();
        String newProjectId = ref.getId();
        String newDescription = currentProject.getDescription() + "\n עותק של פרויקט מאת " + currentProject.getUserName();

        //TODO: לעשות את השיכפול פרויקט למשתמש אחר




        Toast.makeText(this, "עותק של הפרויקט נוצר בהצלחה בתיקייה שלך!", Toast.LENGTH_SHORT).show();
        startActivity(new Intent(ProjectPageActivity.this, ProjectsActivity.class));
        finish();
    }
}
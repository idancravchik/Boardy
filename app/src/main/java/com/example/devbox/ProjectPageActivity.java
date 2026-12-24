package com.example.devbox;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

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
                Log.e("LOAD", "BEFORE");
                currentProject = queryDocumentSnapshots.toObjects(Project.class).get(0);
                Log.e("LOAD", "AFTER");
                loadPreview(currentProject);
                loadValues(currentProject);
            }
        });

    }

    private void loadValues(Project currentProject) {
    }

    private void loadPreview(Project currentProject) {
        WebView webView = findViewById(R.id.wvPreview);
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
}
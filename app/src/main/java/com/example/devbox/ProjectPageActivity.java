package com.example.devbox;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.devbox.db.Comment;
import com.example.devbox.db.Project;
import com.example.devbox.db.Student;
import com.example.devbox.ui.DepthButton;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;

public class ProjectPageActivity extends AppCompatActivity {

    private FirebaseFirestore db;
    private FirebaseAuth mAuth;
    private String currentId;
    private Project currentProject;
    private Student currentStudent;
    private TextView tvProjectName;
    private TextView tvName;
    private TextView tvSchool;
    private TextView tvAvatar;
    private TextView tvCreatedAt;
    private TextView tvDescription;
    private TextInputLayout etComment;
    private DepthButton btnDuplicate;
    private DepthButton btnUpload;
    private RecyclerView rvComments;
    private CommentsAdapter commentsAdapter;
    private ImageView btnSend;
    private WebView webView;
    private String cCode;
    private ArrayList<Comment> comments = new ArrayList<>();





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
        etComment = findViewById(R.id.etComment);
        btnDuplicate = findViewById(R.id.btnDuplicate);
        btnUpload = findViewById(R.id.btnUploadPublic);
        btnSend = findViewById(R.id.btnSend);

        rvComments = findViewById(R.id.rvComments);
        rvComments.setLayoutManager(new LinearLayoutManager(this));
        commentsAdapter = new CommentsAdapter(comments);
        rvComments.setAdapter(commentsAdapter);

        currentId = getIntent().getStringExtra("projectId"); //הגנה אם בטעות הגיעו לעמוד בלי פרויקט או שהפרויקט נמחק
        if (currentId == null) {
            finish();
        }

        db.collection("users").document(mAuth.getCurrentUser().getUid()).get().addOnSuccessListener(documentSnapshot -> currentStudent = documentSnapshot.toObject(Student.class));

        //שליפת הפרויקט מהפיירבייס וטעינה שלו למסך
        db.collection("projects").whereEqualTo("id", currentId).get().addOnSuccessListener(queryDocumentSnapshots -> {
            currentProject = queryDocumentSnapshots.toObjects(Project.class).get(0);
            loadPreview(currentProject);
            loadValues(currentProject);
            loadComments(currentProject);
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

        btnSend.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                etComment.setEnabled(false);
                addComment(etComment.getEditText().getText().toString());
                etComment.setEnabled(true);
            }
        });

    }

    private void addComment(String comment) {
        DocumentReference ref = db.collection("comments").document();
        String id = ref.getId();

        Comment newComment = new Comment(
                id,
                currentProject.getId(),
                currentStudent.getFullName(),
                comment,
                System.currentTimeMillis()
        );

        ref.set(newComment).addOnSuccessListener(unused -> loadComments(currentProject));
    }

    private void loadComments(Project currentProject) {
        db.collection("comments").whereEqualTo("projectId", currentProject.getId()).get().addOnSuccessListener(queryDocumentSnapshots -> {
        comments.clear();
        comments.addAll(queryDocumentSnapshots.toObjects(Comment.class));
        commentsAdapter.updateList(comments);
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

            Project project = new Project(
                    newProjectId,
                    currentProject.getTitle(),
                    newDescription,
                    currentProject.getBlocksData(),
                    currentProject.getPort1Sensor(),
                    currentProject.getPort2Sensor(),
                    false,
                    currentStudent.getId(),
                    currentStudent.getFullName(),
                    currentStudent.getSchool(),
                    currentProject.getCreatedAt(),
                    System.currentTimeMillis());
            ref.set(project).addOnSuccessListener(unused -> {
                Toast.makeText(ProjectPageActivity.this, "עותק של הפרויקט נוצר בהצלחה בתיקייה שלך!", Toast.LENGTH_SHORT).show();
                startActivity(new Intent(ProjectPageActivity.this, ProjectsActivity.class));
                finish();
            }).addOnFailureListener(e -> Toast.makeText(ProjectPageActivity.this, "שגיאה ביצירת הפרויקט!", Toast.LENGTH_SHORT).show());
    }



    private class CommentsAdapter extends RecyclerView.Adapter<CommentsAdapter.CommentViewHolder> {

        private ArrayList<Comment> commentsList;
        private final String[] COLORS = {
                "#D32F2F", "#C2185B", "#7B1FA2", "#512DA8",
                "#303F9F", "#1976D2", "#0097A7", "#00796B",
                "#388E3C", "#F57C00", "#E64A19", "#5D4037"
        };

        public CommentsAdapter(ArrayList<Comment> commentsList) {
            this.commentsList = commentsList;
        }

        @NonNull
        @Override
        public CommentViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_comment, parent, false);
            return new CommentViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull CommentViewHolder holder, int position) {
            Comment comment = commentsList.get(position);

            holder.tvDescription.setText(comment.getText());

            String userName = comment.getUserName();
            if (userName != null && !userName.trim().isEmpty()) {
                String cleanName = userName.trim();
                holder.tvCreatorName.setText(cleanName);
                holder.tvAvatar.setText(cleanName.substring(0, 1).toUpperCase());

                int index = Math.abs(cleanName.hashCode()) % COLORS.length;
                holder.tvAvatar.setBackgroundTintList(
                        ColorStateList.valueOf(Color.parseColor(COLORS[index]))
                );
            } else {
                holder.tvCreatorName.setText("משתמש אנונימי");
                holder.tvAvatar.setText("?");
                holder.tvAvatar.setBackgroundTintList(
                        ColorStateList.valueOf(Color.parseColor("#757575"))
                );
            }
        }

        @Override
        public int getItemCount() {
            return commentsList != null ? commentsList.size() : 0;
        }

        public void updateList(ArrayList<Comment> newCommentsList) {
            this.commentsList = newCommentsList;
            notifyDataSetChanged();
        }

        public void addCommentItem(Comment comment) {
            this.commentsList.add(comment);
            notifyItemInserted(this.commentsList.size() - 1);
        }

        class CommentViewHolder extends RecyclerView.ViewHolder {
            TextView tvAvatar;
            TextView tvCreatorName;
            TextView tvDescription;

            public CommentViewHolder(@NonNull View itemView) {
                super(itemView);
                tvAvatar = itemView.findViewById(R.id.tvAvatar);
                tvCreatorName = itemView.findViewById(R.id.tvCreatorName);
                tvDescription = itemView.findViewById(R.id.tvDescription);
            }
        }
    }

}
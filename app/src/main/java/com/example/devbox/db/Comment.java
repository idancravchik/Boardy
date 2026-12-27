package com.example.devbox.db;

public class Comment {
    private String id;
    private String projectId;
    private String userName;
    private String text;
    private long createdAt;

    public Comment() {}

    public Comment(String id, String projectId, String userName, String text, long createdAt) {
        this.id = id;
        this.projectId = projectId;
        this.userName = userName;
        this.text = text;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = projectId;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }
}

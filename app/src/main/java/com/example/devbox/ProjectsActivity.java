package com.example.devbox;

import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;

public class ProjectsActivity extends AppCompatActivity {

    BottomNavigationView nvProjects;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_projects);

        nvProjects = findViewById(R.id.nvProjects);

        if (savedInstanceState == null) {
            replaceFragment(new PrivateProjectsFragment());
        }

        nvProjects.setOnItemSelectedListener(menuItem -> {
            int id = menuItem.getItemId();
            if (id == R.id.nav_private) {
                replaceFragment(new PrivateProjectsFragment());
                return true;
            } else if (id == R.id.nav_public){
                replaceFragment(new PublicProjectsFragment());
                return true;
            }

            return false;
        });
    }

    private void replaceFragment(Fragment fragment) {
        getSupportFragmentManager().beginTransaction().replace(R.id.fragmentview, fragment).commit();
    }
}
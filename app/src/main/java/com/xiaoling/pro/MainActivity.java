
package com.xiaoling.pro;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
public class MainActivity extends AppCompatActivity {
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        new AlertDialog.Builder(this).setTitle("欢迎使用").setMessage("作者：玄意\n反馈邮箱：18473799542@163.com").setPositiveButton("我知道了", null).show();
    }
}

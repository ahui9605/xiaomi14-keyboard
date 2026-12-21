package com.kingzcheung.xime.english

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * BRO-467 调试页（只在 debug 包里）：顶上放一个指定类型的输入框并自动聚焦，模拟器上验英文纠错按框分流用。
 *
 *   adb shell am start -n com.ximegboard/com.kingzcheung.xime.english.EnglishFieldTestActivity --es field url
 *
 * field：plain（普通，句首大写）/ lower（普通，不自动大写）/ url / email / search（NO_SUGGESTIONS）/ password。
 * 输入框 resource-id 是 english_test_field，读回用 uiautomator dump。
 */
class EnglishFieldTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val field = intent.getStringExtra("field") ?: "plain"
        val base = InputType.TYPE_CLASS_TEXT
        val type = when (field) {
            "lower" -> base
            "url" -> base or InputType.TYPE_TEXT_VARIATION_URI
            "email" -> base or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            "search" -> base or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            "password" -> base or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else -> base or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val edit = EditText(this).apply {
            id = FIELD_ID
            inputType = type
            hint = "english_test_field:$field"
            textSize = 22f
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 96, 32, 32)
            addView(TextView(this@EnglishFieldTestActivity).apply { text = "BRO-467 field=$field" })
            addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setContentView(root)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        edit.requestFocus()
    }

    companion object {
        private const val FIELD_ID = 0x467
    }
}

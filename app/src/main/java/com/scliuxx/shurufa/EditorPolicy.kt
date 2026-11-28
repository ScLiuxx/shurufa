package com.scliuxx.shurufa

import android.text.InputType
import android.view.inputmethod.EditorInfo

internal data class EditorPolicy(
    val chinese: Boolean,
    val numeric: Boolean,
    val privateField: Boolean,
    val learningAllowed: Boolean,
    val clipboardAllowed: Boolean,
    val clipboardHistoryAllowed: Boolean,
    val action: Int,
    val actionLabel: String?,
    val customAction: Boolean,
    val rawInput: Boolean,
    val decimal: Boolean,
    val signed: Boolean,
    val phone: Boolean,
) {
    companion object {
        fun from(inputType: Int, imeOptions: Int, actionId: Int = 0, label: String? = null): EditorPolicy {
            val type = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val numeric = type == InputType.TYPE_CLASS_NUMBER || type == InputType.TYPE_CLASS_PHONE ||
                type == InputType.TYPE_CLASS_DATETIME
            val password = when (type) {
                InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
            val direct = variation in setOf(
                InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            )
            val chinese = type == InputType.TYPE_CLASS_TEXT && !password && !direct
            val clipboard = type == InputType.TYPE_CLASS_TEXT && !password
            val personalization = imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
            val noAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            val custom = !noAction && !label.isNullOrBlank()
            val action = when {
                noAction -> EditorInfo.IME_ACTION_NONE
                custom -> actionId
                else -> imeOptions and EditorInfo.IME_MASK_ACTION
            }
            return EditorPolicy(
                chinese = chinese, numeric = numeric, privateField = password,
                learningAllowed = chinese && personalization,
                clipboardAllowed = clipboard, clipboardHistoryAllowed = clipboard && personalization,
                action = action, actionLabel = if (custom) label else null, customAction = custom,
                rawInput = inputType == InputType.TYPE_NULL,
                decimal = type == InputType.TYPE_CLASS_NUMBER && inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0,
                signed = type == InputType.TYPE_CLASS_NUMBER && inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0,
                phone = type == InputType.TYPE_CLASS_PHONE,
            )
        }
    }
}

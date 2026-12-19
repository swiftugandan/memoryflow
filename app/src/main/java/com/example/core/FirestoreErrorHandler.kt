package com.example.core

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import org.json.JSONObject

private const val TAG = "MemoryFlowFirestore"

object FirestoreErrorHandler {
    fun logError(operation: String, path: String, error: Throwable) {
        val user = Firebase.auth.currentUser
        val payload = JSONObject().apply {
            put("operation", operation)
            put("path", path)
            put("error", error.message ?: error.javaClass.simpleName)
            put("uid", user?.uid ?: "anonymous")
            put("email", user?.email ?: "none")
            if (error is FirebaseFirestoreException) {
                put("code", error.code.name)
            }
        }
        Log.e(TAG, payload.toString(), error)
    }

    fun userMessage(error: Throwable, fallback: String = "Unable to sync right now."): String {
        val code = (error as? FirebaseFirestoreException)?.code
        return when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Access denied. Please sign in again to sync your memories."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Offline right now. Changes will sync automatically when reconnected."
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Connection timed out. Please try again."
            else -> error.message?.take(120) ?: fallback
        }
    }
}

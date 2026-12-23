package com.example.data.remote

import com.example.core.FirestoreErrorHandler
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException

/**
 * Shared Firestore path and error-handling helpers for domain repositories.
 */
internal object FirestoreSupport {

    fun requireUid(): String =
        Firebase.auth.currentUser?.uid ?: throw IllegalStateException("Not authenticated")

    fun userDoc(db: FirebaseFirestore, uid: String): DocumentReference =
        db.collection("users").document(uid)

    fun itemsCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("items")

    fun itemMediaCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("item_media")

    fun projectsCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("projects")

    fun collisionsCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("collisions")

    fun chatCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("chat_messages")

    fun chatThreadsCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("chat_threads")

    fun smartCategoriesCol(db: FirebaseFirestore, uid: String): CollectionReference =
        userDoc(db, uid).collection("smart_categories")

    suspend inline fun <T> safeRepoCall(
        operation: String,
        path: String,
        block: () -> T
    ): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        FirestoreErrorHandler.logError(operation, path, e)
        Result.failure(e)
    }
}

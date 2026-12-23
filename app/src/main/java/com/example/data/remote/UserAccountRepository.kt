package com.example.data.remote

import com.example.data.remote.FirestoreSupport.chatCol
import com.example.data.remote.FirestoreSupport.chatThreadsCol
import com.example.data.remote.FirestoreSupport.collisionsCol
import com.example.data.remote.FirestoreSupport.itemMediaCol
import com.example.data.remote.FirestoreSupport.itemsCol
import com.example.data.remote.FirestoreSupport.projectsCol
import com.example.data.remote.FirestoreSupport.requireUid
import com.example.data.remote.FirestoreSupport.safeRepoCall
import com.example.data.remote.FirestoreSupport.smartCategoriesCol
import com.example.data.remote.FirestoreSupport.userDoc
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await

/**
 * Domain repository responsible for user profile syncing and full account data deletion.
 */
class UserAccountRepository(private val db: FirebaseFirestore) {

    suspend fun syncUserProfile(user: FirebaseUser): Result<Unit> =
        safeRepoCall("syncUserProfile", "users/${user.uid}") {
            val payload = mapOf(
                "displayName" to (user.displayName ?: "MemoryFlow User").take(160),
                "email" to (user.email ?: "").take(254),
                "photoUrl" to user.photoUrl?.toString()?.take(2000),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            userDoc(db, user.uid).set(payload, SetOptions.merge()).await()
            Unit
        }

    suspend fun deleteAllUserData(userId: String): Result<Unit> =
        safeRepoCall("deleteAllUserData", "users/$userId") {
            val uid = requireUid()
            require(uid == userId) { "Unauthorized account deletion target" }
            val collections = listOf(
                itemsCol(db, uid),
                itemMediaCol(db, uid),
                projectsCol(db, uid),
                collisionsCol(db, uid),
                chatCol(db, uid),
                chatThreadsCol(db, uid),
                smartCategoriesCol(db, uid)
            )
            for (col in collections) {
                while (true) {
                    val page = col.limit(350).get().await()
                    if (page.isEmpty) break
                    val batch = db.batch()
                    page.documents.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            runCatching { userDoc(db, uid).delete().await() }
            Unit
        }
}

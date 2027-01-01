package com.example.data

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.storage.StorageException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it is StorageException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

fun friendlyFirebaseError(error: Throwable): String {
    val storageError = generateSequence(error) { it.cause }
        .filterIsInstance<StorageException>()
        .firstOrNull()
    if (storageError != null) {
        return when (storageError.errorCode) {
            StorageException.ERROR_OBJECT_NOT_FOUND,
            StorageException.ERROR_BUCKET_NOT_FOUND ->
                "Firebase Storage is not enabled yet for project ${AppConfig.PROJECT_ID}. Open Firebase Console → Build → Storage → Get started, then publish storage.rules."
            StorageException.ERROR_NOT_AUTHORIZED,
            StorageException.ERROR_NOT_AUTHENTICATED ->
                "Storage upload blocked by rules. Publish the latest storage.rules in Firebase Console → Storage → Rules."
            StorageException.ERROR_QUOTA_EXCEEDED ->
                "Firebase Storage quota exceeded. Check your project plan or free up space."
            StorageException.ERROR_RETRY_LIMIT_EXCEEDED ->
                "Upload timed out on your network. Check your internet connection and retry."
            else -> storageError.localizedMessage
                ?: "Firebase Storage upload failed (code ${storageError.errorCode})."
        }
    }

    val firestoreError = generateSequence(error) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    return when (firestoreError?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Access denied by Firestore security rules. Make sure the latest public rules are deployed."
        FirebaseFirestoreException.Code.UNAVAILABLE ->
            "Firebase backend is unreachable. Check your internet connection and retry."
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "Requested Firestore resource was not found on project ${AppConfig.PROJECT_ID}."
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Firebase quota exceeded for this project. Try again later."
        FirebaseFirestoreException.Code.FAILED_PRECONDITION ->
            "Required Firestore index or precondition is missing for this query."
        else -> firestoreError?.localizedMessage
            ?: error.localizedMessage
            ?: "Unexpected backend error occurred."
    }
}

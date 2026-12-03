package com.sp.dialer

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import java.util.Locale

/**
 * Sign in with a username and password. Behind the scenes the username becomes
 * "username@spdialer.app" (this address is never used to send mail).
 * A login only works if the admin created a profile for it in the "users" collection.
 */
object Auth {
    private const val DOMAIN = "@spdialer.app"

    class Profile(
        val uid: String,
        val username: String,
        val name: String,
        val role: String,
        val active: Boolean,
        val orgId: String
    )

    fun normalize(username: String): String = username.trim().lowercase(Locale.ROOT)

    fun emailFor(username: String): String = normalize(username) + DOMAIN

    fun validUsername(username: String): Boolean = Regex("^[a-z0-9._-]{3,20}$").matches(normalize(username))

    private fun friendly(e: Exception): String {
        return when (e) {
            is FirebaseAuthInvalidUserException, is FirebaseAuthInvalidCredentialsException -> "Wrong username or password."
            is FirebaseNetworkException -> "No internet connection. Check Wi-Fi or mobile data and try again."
            is FirebaseTooManyRequestsException -> "Too many tries. Wait a few minutes and try again."
            else -> "Could not sign in: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    fun loadProfile(uid: String, done: (Profile?, String?) -> Unit) {
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { d ->
                if (!d.exists()) {
                    done(null, "This account has no access. Ask your admin.")
                } else {
                    done(
                        Profile(
                            uid,
                            d.getString("username") ?: "",
                            d.getString("name") ?: "",
                            d.getString("role") ?: "user",
                            d.getBoolean("active") ?: false,
                            d.getString("orgId") ?: "default"
                        ),
                        null
                    )
                }
            }
            .addOnFailureListener { e -> done(null, "Could not load your account: " + (e.message ?: "")) }
    }

    /** Signs in, loads the profile and checks that it matches the tab (User or Admin). */
    fun login(ctx: Context, usernameRaw: String, password: String, wantAdmin: Boolean, done: (Profile?, String?) -> Unit) {
        val username = normalize(usernameRaw)
        if (!validUsername(username) || password.isEmpty()) {
            done(null, "Enter your username and password.")
            return
        }
        val auth = FirebaseAuth.getInstance()
        auth.signInWithEmailAndPassword(emailFor(username), password)
            .addOnSuccessListener { result ->
                val uid = result.user!!.uid
                loadProfile(uid) { profile, error ->
                    if (profile == null) {
                        auth.signOut()
                        done(null, error ?: "This account has no access. Ask your admin.")
                    } else if (!profile.active) {
                        auth.signOut()
                        done(null, "This account is disabled. Ask your admin.")
                    } else if (wantAdmin && profile.role != "admin") {
                        auth.signOut()
                        done(null, "This is not an admin account. Use the User tab.")
                    } else if (!wantAdmin && profile.role == "admin") {
                        auth.signOut()
                        done(null, "This is an admin account. Use the Admin tab.")
                    } else {
                        Store.setProfile(ctx, profile)
                        done(profile, null)
                    }
                }
            }
            .addOnFailureListener { e -> done(null, friendly(e)) }
    }

    fun logout(ctx: Context) {
        FirebaseAuth.getInstance().signOut()
        Store.clearProfile(ctx)
    }

    /* ---------- admin: creating users ---------- */

    // A second Firebase connection, so creating an employee's login does not sign the admin out.
    private fun creatorAuth(ctx: Context): FirebaseAuth {
        val app = try {
            FirebaseApp.getInstance("creator")
        } catch (e: IllegalStateException) {
            FirebaseApp.initializeApp(ctx.applicationContext, FirebaseApp.getInstance().options, "creator")
        }
        return FirebaseAuth.getInstance(app)
    }

    /** Creates the login only (no profile yet). If the login already exists with the same password it is reused. */
    private fun createLogin(ctx: Context, username: String, password: String, done: (String?, String?) -> Unit) {
        val auth = creatorAuth(ctx)
        val email = emailFor(username)
        auth.createUserWithEmailAndPassword(email, password)
            .addOnSuccessListener { r ->
                val uid = r.user!!.uid
                auth.signOut()
                done(uid, null)
            }
            .addOnFailureListener { e ->
                if (e is FirebaseAuthUserCollisionException) {
                    auth.signInWithEmailAndPassword(email, password)
                        .addOnSuccessListener { r2 ->
                            val uid = r2.user!!.uid
                            auth.signOut()
                            done(uid, null)
                        }
                        .addOnFailureListener { done(null, "This username is already taken.") }
                } else if (e is FirebaseAuthWeakPasswordException) {
                    done(null, "Password must be at least 6 characters.")
                } else {
                    done(null, "Could not create the login: " + (e.message ?: e.javaClass.simpleName))
                }
            }
    }

    /** Admin adds an employee: login + profile. Calls [done] with null when everything worked, or an error text. */
    fun addUser(ctx: Context, name: String, usernameRaw: String, password: String, done: (String?) -> Unit) {
        val username = normalize(usernameRaw)
        val admin = FirebaseAuth.getInstance().currentUser
        if (admin == null) {
            done("Please sign in again.")
            return
        }
        if (name.isBlank()) {
            done("Enter the employee name.")
            return
        }
        if (!validUsername(username)) {
            done("Username: 3 to 20 letters, numbers, dot, dash or underscore.")
            return
        }
        if (password.length < 6) {
            done("Password must be at least 6 characters.")
            return
        }
        val db = FirebaseFirestore.getInstance()
        db.collection("users").whereEqualTo("username", username).limit(1).get()
            .addOnSuccessListener { found ->
                if (!found.isEmpty) {
                    done("This username already exists.")
                } else {
                    createLogin(ctx, username, password) { uid, error ->
                        if (uid == null) {
                            done(error)
                        } else {
                            val data = hashMapOf<String, Any>(
                                "username" to username,
                                "name" to name.trim(),
                                "role" to "user",
                                "active" to true,
                                "orgId" to Store.orgId(ctx),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "createdBy" to admin.uid
                            )
                            db.collection("users").document(uid).set(data)
                                .addOnSuccessListener {
                                    audit("user_added", username, name.trim())
                                    done(null)
                                }
                                .addOnFailureListener { e ->
                                    done("The login was created but the profile failed (" + (e.message ?: "") + "). Press Add again.")
                                }
                        }
                    }
                }
            }
            .addOnFailureListener { e -> done("Could not check the username: " + (e.message ?: "")) }
    }

    fun setActive(uid: String, username: String, active: Boolean, done: (String?) -> Unit) {
        FirebaseFirestore.getInstance().collection("users").document(uid).update("active", active)
            .addOnSuccessListener {
                audit(if (active) "user_enabled" else "user_disabled", username, "")
                done(null)
            }
            .addOnFailureListener { e -> done("Could not change: " + (e.message ?: "")) }
    }

    fun removeUser(uid: String, username: String, done: (String?) -> Unit) {
        FirebaseFirestore.getInstance().collection("users").document(uid).delete()
            .addOnSuccessListener {
                audit("user_removed", username, "")
                done(null)
            }
            .addOnFailureListener { e -> done("Could not remove: " + (e.message ?: "")) }
    }

    /** Every admin action is written down (the admin cannot erase it later). */
    fun audit(action: String, target: String, details: String) {
        val admin = FirebaseAuth.getInstance().currentUser ?: return
        val data = hashMapOf<String, Any>(
            "at" to FieldValue.serverTimestamp(),
            "by" to admin.uid,
            "action" to action,
            "target" to target,
            "details" to details
        )
        FirebaseFirestore.getInstance().collection("audit").add(data)
    }
}

package com.example.data.remote

import com.example.security.AccountPrincipal
import retrofit2.http.Body
import retrofit2.http.POST

data class Credentials(val username: String, val password: String)
data class RefreshRequest(val refreshToken: String)
data class AuthUserResponse(val user: AccountPrincipal)
data class AuthTokens(val user: AccountPrincipal, val accessToken: String, val refreshToken: String,
    val accessExpiresAt: String, val refreshExpiresAt: String)
interface AuthApiService {
    @POST("auth/register") suspend fun register(@Body body: Credentials): AuthUserResponse
    @POST("auth/login") suspend fun login(@Body body: Credentials): AuthTokens
    @POST("auth/refresh") suspend fun refresh(@Body body: RefreshRequest): AuthTokens
    @POST("auth/logout") suspend fun logout(@Body body: RefreshRequest)
}

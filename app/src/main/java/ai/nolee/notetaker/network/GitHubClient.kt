package ai.nolee.notetaker.network

import ai.nolee.notetaker.ProviderConfig

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.net.URLEncoder
import ai.nolee.notetaker.validation.AppDiagnostics
import android.content.Context
import java.io.File

class GitHubClient {
    private val http=OkHttpClient.Builder().followRedirects(false).build()
    private fun api(path:String)="https://api.github.com/repos/${ProviderConfig.GITHUB_OWNER}/${ProviderConfig.GITHUB_REPO}/contents/"+path.split('/').joinToString("/"){URLEncoder.encode(it,"UTF-8").replace("+","%20")}
    suspend fun put(path:String,content:String,message:String):Boolean=withContext(Dispatchers.IO){
        if (!ProviderConfig.sync) return@withContext false
        val repo = "https://api.github.com/repos/${ProviderConfig.GITHUB_OWNER}/${ProviderConfig.GITHUB_REPO}"
        val verify = Request.Builder().url(repo).header("Authorization", "Bearer ${ProviderConfig.GITHUB_TOKEN}").build()
        http.newCall(verify).execute().use { response ->
            check(response.isSuccessful && JSONObject(response.body!!.string()).optBoolean("private")) {
                "Choose a private GitHub repository"
            }
        }
        if(listOf(ProviderConfig.GITHUB_TOKEN,ProviderConfig.GITHUB_OWNER,ProviderConfig.GITHUB_REPO).any{it.isBlank()})return@withContext false
        val sha=getSha(path)
        val json=JSONObject().put("message",message).put("branch",ProviderConfig.GITHUB_BRANCH)
            .put("content",Base64.encodeToString(content.toByteArray(),Base64.NO_WRAP))
        if(sha!=null)json.put("sha",sha)
        val req=Request.Builder().url(api(path)).header("Authorization","Bearer ${ProviderConfig.GITHUB_TOKEN}").header("Accept","application/vnd.github+json")
            .put(json.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use{response->
            if(!response.isSuccessful)AppDiagnostics.event("github","upload_failed",mapOf("path" to path,"http_code" to response.code))
            response.isSuccessful
        }
    }
    /** Only a current byte-for-byte match can authorise local expiry. */
    suspend fun matches(path: String, local: File): Boolean = withContext(Dispatchers.IO) {
        if (!ProviderConfig.sync || !local.isFile) return@withContext false
        val url = api(path) + "?ref=" + URLEncoder.encode(ProviderConfig.GITHUB_BRANCH, "UTF-8")
        val req = Request.Builder().url(url).header("Authorization", "Bearer " + ProviderConfig.GITHUB_TOKEN)
            .header("Accept", "application/vnd.github.raw+json").build()
        http.newCall(req).execute().use { response ->
            response.code == 200 && response.body?.bytes()?.contentEquals(local.readBytes()) == true
        }
    }

    private fun getSha(path:String):String?{
        val req=Request.Builder().url(api(path)+"?ref="+URLEncoder.encode(ProviderConfig.GITHUB_BRANCH,"UTF-8")).header("Authorization","Bearer ${ProviderConfig.GITHUB_TOKEN}").header("Accept","application/vnd.github+json").build()
        return http.newCall(req).execute().use{r->if(r.code==404)null else if(r.isSuccessful)JSONObject(r.body!!.string()).optString("sha").ifBlank{null}else error("GitHub GET ${r.code}")}
    }
}

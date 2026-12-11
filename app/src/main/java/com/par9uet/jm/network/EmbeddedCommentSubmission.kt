package com.par9uet.jm.network

import com.par9uet.jm.core.network.OfficialApiSignature
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.net.model.JmApiResponse
import io.github.jukomu.jmcomic.core.parser.ApiParser
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request

/** Parse the acknowledgement without depending on the SDK's private cached login username. */
internal fun submitEmbeddedComment(client: JmApiClient, comicId: String, content: String, parentId: String?) {
    val timestamp = (System.currentTimeMillis() / 1_000).toString()
    val url = HttpUrl.Builder().scheme("https").host(JmConstants.PLACEHOLDER_HOST)
        .addPathSegment(JmConstants.API_COMMENT).build()
    val form = FormBody.Builder().add("aid", comicId).add("comment", content)
        .add("comment_id", parentId ?: "0").build()
    val request = Request.Builder().url(url)
        .header("Token", OfficialApiSignature.token(timestamp))
        .header("Tokenparam", OfficialApiSignature.tokenParam(timestamp))
        .post(form).build()
    val response = JmApiResponse(client.executeRequest(request), timestamp)
    response.requireSuccess()
    ApiParser.parseCommentSubmitResult(response.decodedData, comicId, content, "")
}

package com.venora.api.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.util.Map;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the API like the web app does: JSON bodies, CSRF token and the session cookie. */
public class TestApi {

	private final MockMvcTester mvc;

	private final JsonMapper json;

	public TestApi(MockMvcTester mvc, JsonMapper json) {
		this.mvc = mvc;
		this.json = json;
	}

	public MvcTestResult get(String uri, Cookie session) {
		return call(HttpMethod.GET, uri, null, session, Map.of());
	}

	public MvcTestResult post(String uri, Object body, Cookie session) {
		return call(HttpMethod.POST, uri, body, session, Map.of());
	}

	public MvcTestResult post(String uri, Object body, Cookie session, Map<String, String> headers) {
		return call(HttpMethod.POST, uri, body, session, headers);
	}

	public MvcTestResult put(String uri, Object body, Cookie session) {
		return call(HttpMethod.PUT, uri, body, session, Map.of());
	}

	public MvcTestResult patch(String uri, Object body, Cookie session) {
		return call(HttpMethod.PATCH, uri, body, session, Map.of());
	}

	public MvcTestResult delete(String uri, Cookie session) {
		return call(HttpMethod.DELETE, uri, null, session, Map.of());
	}

	public MvcTestResult call(HttpMethod method, String uri, Object body, Cookie session, Map<String, String> headers) {
		var request = mvc.method(method).uri(uri).with(csrf()).accept(MediaType.APPLICATION_JSON);
		if (session != null) {
			request = request.cookie(session);
		}
		for (var header : headers.entrySet()) {
			request = request.header(header.getKey(), header.getValue());
		}
		if (body != null) {
			request = request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
		}
		return request.exchange();
	}

	public JsonNode body(MvcTestResult result) {
		try {
			return json.readTree(result.getResponse().getContentAsString());
		}
		catch (java.io.UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The session cookie set by a sign-in response. */
	public static Cookie sessionCookie(MvcTestResult result) {
		Cookie cookie = result.getResponse().getCookie("venora_session");
		if (cookie == null || cookie.getValue().isEmpty()) {
			throw new AssertionError("No session cookie in response: " + result.getResponse().getStatus());
		}
		return new Cookie(cookie.getName(), cookie.getValue());
	}

}

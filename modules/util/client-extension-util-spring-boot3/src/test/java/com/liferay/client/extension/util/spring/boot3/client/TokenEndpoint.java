/**
 * SPDX-FileCopyrightText: (c) 2026 Liferay, Inc. https://liferay.com
 * SPDX-License-Identifier: LGPL-2.1-or-later OR LicenseRef-Liferay-DXP-EULA-2.0.0-2023-06
 */

package com.liferay.client.extension.util.spring.boot3.client;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import java.net.InetSocketAddress;
import java.net.URLDecoder;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @author Allen Ziegenfus
 */
public class TokenEndpoint {

	public TokenEndpoint() throws IOException {
		_httpServer = HttpServer.create(
			new InetSocketAddress("localhost", 0), 0);

		_httpServer.createContext("/o/oauth2/token", this::_handleToken);
		_httpServer.createContext("/resource", this::_handleResource);

		_httpServer.start();
	}

	public void clear() {
		_authorizations.clear();
		_tokenRequests.clear();
	}

	public List<String> getAuthorizations() {
		return _authorizations;
	}

	public String getMainDomain() {
		InetSocketAddress inetSocketAddress = _httpServer.getAddress();

		return "localhost:" + inetSocketAddress.getPort();
	}

	public List<Map<String, String>> getTokenRequests() {
		return _tokenRequests;
	}

	public String getURL() {
		return "http://" + getMainDomain();
	}

	public void stop() {
		_httpServer.stop(0);
	}

	private void _handleResource(HttpExchange httpExchange) throws IOException {
		Headers headers = httpExchange.getRequestHeaders();

		_authorizations.add(headers.getFirst("Authorization"));

		_respond(httpExchange, "text/plain", "ok");
	}

	private void _handleToken(HttpExchange httpExchange) throws IOException {
		String body;

		try (InputStream inputStream = httpExchange.getRequestBody()) {
			body = new String(
				inputStream.readAllBytes(), StandardCharsets.UTF_8);
		}

		Map<String, String> parameters = _parseForm(body);

		Headers headers = httpExchange.getRequestHeaders();

		String authorization = headers.getFirst("Authorization");

		if (authorization != null) {
			parameters.put("Authorization", authorization);
		}

		_tokenRequests.add(parameters);

		_respond(
			httpExchange, "application/json",
			"{\"access_token\": \"token-" + _tokenRequests.size() +
				"\", \"expires_in\": 600, \"token_type\": \"Bearer\"}");
	}

	private Map<String, String> _parseForm(String body) {
		Map<String, String> parameters = new LinkedHashMap<>();

		for (String pair : body.split("&")) {
			int index = pair.indexOf('=');

			if (index < 0) {
				continue;
			}

			parameters.put(
				URLDecoder.decode(
					pair.substring(0, index), StandardCharsets.UTF_8),
				URLDecoder.decode(
					pair.substring(index + 1), StandardCharsets.UTF_8));
		}

		return parameters;
	}

	private void _respond(
			HttpExchange httpExchange, String contentType, String body)
		throws IOException {

		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

		Headers headers = httpExchange.getResponseHeaders();

		headers.add("Content-Type", contentType);

		httpExchange.sendResponseHeaders(200, bytes.length);

		try (OutputStream outputStream = httpExchange.getResponseBody()) {
			outputStream.write(bytes);
		}
	}

	private final List<String> _authorizations = Collections.synchronizedList(
		new ArrayList<>());
	private final HttpServer _httpServer;
	private final List<Map<String, String>> _tokenRequests =
		Collections.synchronizedList(new ArrayList<>());

}
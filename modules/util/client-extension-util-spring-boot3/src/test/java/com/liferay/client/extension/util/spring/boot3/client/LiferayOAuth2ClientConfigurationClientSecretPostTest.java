/**
 * SPDX-FileCopyrightText: (c) 2026 Liferay, Inc. https://liferay.com
 * SPDX-License-Identifier: LGPL-2.1-or-later OR LicenseRef-Liferay-DXP-EULA-2.0.0-2023-06
 */

package com.liferay.client.extension.util.spring.boot3.client;

import java.util.List;
import java.util.Map;

import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.DelegatingOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.reactive.function.client.ServerOAuth2AuthorizedClientExchangeFilterFunction;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * @author Allen Ziegenfus
 */
@ContextConfiguration(
	classes = {
		LiferayOAuth2AccessTokenManager.class,
		LiferayOAuth2ClientConfiguration.class
	}
)
@RunWith(SpringJUnit4ClassRunner.class)
public class LiferayOAuth2ClientConfigurationClientSecretPostTest {

	@DynamicPropertySource
	public static void setProperties(
			DynamicPropertyRegistry dynamicPropertyRegistry)
		throws Exception {

		_tokenEndpoint = new TokenEndpoint();

		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.domains", _tokenEndpoint::getMainDomain);
		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.mainDomain", _tokenEndpoint::getMainDomain);

		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.server.protocol", () -> "http");
		dynamicPropertyRegistry.add(
			"liferay.oauth.application.external.reference.codes",
			() -> "able-secret,baker-no-secret");
		dynamicPropertyRegistry.add(
			"liferay.oauth.private.key.path",
			() -> "/nonexistent/oauth2-private-key/private.key");

		dynamicPropertyRegistry.add(
			"able-secret.oauth2.headless.server.client.id", () -> "id-able");
		dynamicPropertyRegistry.add(
			"able-secret.oauth2.headless.server.client.secret",
			() -> "secret-able");
		dynamicPropertyRegistry.add(
			"baker-no-secret.oauth2.headless.server.client.id",
			() -> "id-baker");
	}

	@AfterClass
	public static void tearDownClass() {
		_tokenEndpoint.stop();
	}

	@Before
	public void setUp() {
		_tokenEndpoint.clear();
	}

	@Test
	public void testAccessTokenResponseClient() {
		DelegatingOAuth2AuthorizedClientProvider
			delegatingOAuth2AuthorizedClientProvider =
				(DelegatingOAuth2AuthorizedClientProvider)
					ReflectionTestUtils.getField(
						_authorizedClientServiceOAuth2AuthorizedClientManager,
						"authorizedClientProvider");

		List<?> authorizedClientProviders =
			(List<?>)ReflectionTestUtils.getField(
				delegatingOAuth2AuthorizedClientProvider,
				"authorizedClientProviders");

		Object defaultAccessTokenResponseClient = ReflectionTestUtils.getField(
			new ClientCredentialsOAuth2AuthorizedClientProvider(),
			"accessTokenResponseClient");

		Object accessTokenResponseClient = ReflectionTestUtils.getField(
			authorizedClientProviders.get(0), "accessTokenResponseClient");

		Assert.assertEquals(
			defaultAccessTokenResponseClient.getClass(),
			accessTokenResponseClient.getClass());

		Assert.assertEquals(
			authorizedClientProviders.toString(), 1,
			authorizedClientProviders.size());
	}

	@Test
	public void testClientRegistrations() {
		ClientRegistration clientRegistration =
			_clientRegistrationRepository.findByRegistrationId("able-secret");

		Assert.assertEquals(
			ClientAuthenticationMethod.CLIENT_SECRET_POST,
			clientRegistration.getClientAuthenticationMethod());
		Assert.assertEquals(
			"secret-able", clientRegistration.getClientSecret());

		Assert.assertNull(
			_clientRegistrationRepository.findByRegistrationId(
				"baker-no-secret"));
	}

	@Test
	public void testGetAuthorization() {
		Assert.assertEquals(
			"Bearer token-1",
			_liferayOAuth2AccessTokenManager.getAuthorization("able-secret"));

		List<Map<String, String>> tokenRequests =
			_tokenEndpoint.getTokenRequests();

		_assertClientSecretPost(tokenRequests.get(0));

		Assert.assertEquals(tokenRequests.toString(), 1, tokenRequests.size());
	}

	@Test
	public void testWebClient() {
		Assert.assertEquals(
			"ok",
			_webClient.get(
			).uri(
				_tokenEndpoint.getURL() + "/resource"
			).attributes(
				ServerOAuth2AuthorizedClientExchangeFilterFunction.
					clientRegistrationId("able-secret")
			).retrieve(
			).bodyToMono(
				String.class
			).block());

		List<Map<String, String>> tokenRequests =
			_tokenEndpoint.getTokenRequests();

		_assertClientSecretPost(tokenRequests.get(0));

		Assert.assertEquals(tokenRequests.toString(), 1, tokenRequests.size());

		Assert.assertEquals(
			List.of("Bearer token-1"), _tokenEndpoint.getAuthorizations());
	}

	private void _assertClientSecretPost(Map<String, String> tokenRequest) {
		Assert.assertNull(tokenRequest.get("Authorization"));
		Assert.assertNull(tokenRequest.get("client_assertion"));
		Assert.assertEquals("id-able", tokenRequest.get("client_id"));
		Assert.assertEquals("secret-able", tokenRequest.get("client_secret"));
		Assert.assertEquals(
			tokenRequest.toString(), "client_credentials",
			tokenRequest.get("grant_type"));
	}

	private static TokenEndpoint _tokenEndpoint;

	@Autowired
	private AuthorizedClientServiceOAuth2AuthorizedClientManager
		_authorizedClientServiceOAuth2AuthorizedClientManager;

	@Autowired
	private ClientRegistrationRepository _clientRegistrationRepository;

	@Autowired
	private LiferayOAuth2AccessTokenManager _liferayOAuth2AccessTokenManager;

	@Autowired
	private WebClient _webClient;

}
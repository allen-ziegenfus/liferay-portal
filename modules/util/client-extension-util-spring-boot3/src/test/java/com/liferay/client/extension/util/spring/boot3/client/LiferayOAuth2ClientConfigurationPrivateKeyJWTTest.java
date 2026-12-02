/**
 * SPDX-FileCopyrightText: (c) 2026 Liferay, Inc. https://liferay.com
 * SPDX-License-Identifier: LGPL-2.1-or-later OR LicenseRef-Liferay-DXP-EULA-2.0.0-2023-06
 */

package com.liferay.client.extension.util.spring.boot3.client;

import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.file.Files;
import java.nio.file.Path;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;

import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.reactive.function.client.ServerOAuth2AuthorizedClientExchangeFilterFunction;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;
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
public class LiferayOAuth2ClientConfigurationPrivateKeyJWTTest {

	@DynamicPropertySource
	public static void setProperties(
			DynamicPropertyRegistry dynamicPropertyRegistry)
		throws Exception {

		_tokenEndpoint = new TokenEndpoint();

		KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");

		keyPairGenerator.initialize(2048);

		_keyPair = keyPairGenerator.generateKeyPair();

		PrivateKey privateKey = _keyPair.getPrivate();

		Base64.Encoder encoder = Base64.getMimeEncoder(64, new byte[] {'\n'});

		String pem = encoder.encodeToString(privateKey.getEncoded());

		Path path = Files.createTempDirectory("oauth2-private-key");

		Files.writeString(
			path.resolve("private.key"),
			"-----BEGIN PRIVATE KEY-----\n" + pem +
				"\n-----END PRIVATE KEY-----\n");

		Files.writeString(
			path.resolve(
				"charlie-key-directory.oauth2.headless.server.client.id"),
			"id-charlie\n");

		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.domains", _tokenEndpoint::getMainDomain);
		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.mainDomain", _tokenEndpoint::getMainDomain);
		dynamicPropertyRegistry.add(
			"com.liferay.lxc.dxp.server.protocol", () -> "http");
		dynamicPropertyRegistry.add(
			"liferay.oauth.application.external.reference.codes",
			() ->
				"able-secret,baker-key,charlie-key-directory," +
					"dog-secret-and-key");
		dynamicPropertyRegistry.add(
			"liferay.oauth.private.key.path",
			() -> String.valueOf(path.resolve("private.key")));

		dynamicPropertyRegistry.add(
			"able-secret.oauth2.headless.server.client.id", () -> "id-able");
		dynamicPropertyRegistry.add(
			"able-secret.oauth2.headless.server.client.secret",
			() -> "secret-able");
		dynamicPropertyRegistry.add(
			"baker-key.oauth2.headless.server.client.id", () -> "id-baker");
		dynamicPropertyRegistry.add(
			"dog-secret-and-key.oauth2.headless.server.client.id",
			() -> "id-dog");
		dynamicPropertyRegistry.add(
			"dog-secret-and-key.oauth2.headless.server.client.secret",
			() -> "secret-dog");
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
	public void testClientRegistrations() {
		_assertClientAuthenticationMethod(
			ClientAuthenticationMethod.CLIENT_SECRET_POST, "able-secret");
		_assertClientAuthenticationMethod(
			ClientAuthenticationMethod.CLIENT_SECRET_POST,
			"dog-secret-and-key");
		_assertClientAuthenticationMethod(
			ClientAuthenticationMethod.PRIVATE_KEY_JWT, "baker-key");
		_assertClientAuthenticationMethod(
			ClientAuthenticationMethod.PRIVATE_KEY_JWT,
			"charlie-key-directory");
	}

	@Test
	public void testGetAuthorization() throws Exception {
		Assert.assertEquals(
			"Bearer token-1",
			_liferayOAuth2AccessTokenManager.getAuthorization("able-secret"));
		Assert.assertEquals(
			"Bearer token-2",
			_liferayOAuth2AccessTokenManager.getAuthorization("baker-key"));
		Assert.assertEquals(
			"Bearer token-3",
			_liferayOAuth2AccessTokenManager.getAuthorization(
				"charlie-key-directory"));
		Assert.assertEquals(
			"Bearer token-4",
			_liferayOAuth2AccessTokenManager.getAuthorization(
				"dog-secret-and-key"));

		List<Map<String, String>> tokenRequests =
			_tokenEndpoint.getTokenRequests();

		_assertClientSecretPost("id-able", "secret-able", tokenRequests.get(0));
		_assertPrivateKeyJWT("id-baker", tokenRequests.get(1));
		_assertPrivateKeyJWT("id-charlie", tokenRequests.get(2));
		_assertClientSecretPost("id-dog", "secret-dog", tokenRequests.get(3));

		Assert.assertEquals(tokenRequests.toString(), 4, tokenRequests.size());
	}

	@Test
	public void testWebClient() throws Exception {
		_assertGetResource("able-secret");
		_assertGetResource("baker-key");

		List<Map<String, String>> tokenRequests =
			_tokenEndpoint.getTokenRequests();

		_assertClientSecretPost("id-able", "secret-able", tokenRequests.get(0));
		_assertPrivateKeyJWT("id-baker", tokenRequests.get(1));

		Assert.assertEquals(tokenRequests.toString(), 2, tokenRequests.size());

		Assert.assertEquals(
			List.of("Bearer token-1", "Bearer token-2"),
			_tokenEndpoint.getAuthorizations());
	}

	private void _assertClientAuthenticationMethod(
		ClientAuthenticationMethod clientAuthenticationMethod,
		String externalReferenceCode) {

		ClientRegistration clientRegistration =
			_clientRegistrationRepository.findByRegistrationId(
				externalReferenceCode);

		Assert.assertEquals(
			clientAuthenticationMethod,
			clientRegistration.getClientAuthenticationMethod());
	}

	private void _assertClientSecretPost(
		String clientId, String clientSecret,
		Map<String, String> tokenRequest) {

		Assert.assertNull(tokenRequest.get("Authorization"));
		Assert.assertNull(tokenRequest.get("client_assertion"));
		Assert.assertEquals(clientId, tokenRequest.get("client_id"));
		Assert.assertEquals(clientSecret, tokenRequest.get("client_secret"));
		Assert.assertEquals(
			tokenRequest.toString(), "client_credentials",
			tokenRequest.get("grant_type"));
	}

	private void _assertGetResource(String externalReferenceCode) {
		Assert.assertEquals(
			"ok",
			_webClient.get(
			).uri(
				_tokenEndpoint.getURL() + "/resource"
			).attributes(
				ServerOAuth2AuthorizedClientExchangeFilterFunction.
					clientRegistrationId(externalReferenceCode)
			).retrieve(
			).bodyToMono(
				String.class
			).block());
	}

	private void _assertPrivateKeyJWT(
			String clientId, Map<String, String> tokenRequest)
		throws Exception {

		Assert.assertNull(tokenRequest.get("Authorization"));
		Assert.assertEquals(
			"urn:ietf:params:oauth:client-assertion-type:jwt-bearer",
			tokenRequest.get("client_assertion_type"));
		Assert.assertEquals(clientId, tokenRequest.get("client_id"));
		Assert.assertNull(tokenRequest.get("client_secret"));
		Assert.assertEquals(
			tokenRequest.toString(), "client_credentials",
			tokenRequest.get("grant_type"));

		SignedJWT signedJWT = SignedJWT.parse(
			tokenRequest.get("client_assertion"));

		Assert.assertTrue(
			signedJWT.verify(
				new RSASSAVerifier((RSAPublicKey)_keyPair.getPublic())));

		JWSHeader jwsHeader = signedJWT.getHeader();

		Assert.assertNotNull(jwsHeader.getKeyID());

		JWTClaimsSet jwtClaimsSet = signedJWT.getJWTClaimsSet();

		Assert.assertEquals(
			List.of(_tokenEndpoint.getURL() + "/o/oauth2/token"),
			jwtClaimsSet.getAudience());

		Date expirationTime = jwtClaimsSet.getExpirationTime();

		Assert.assertTrue(expirationTime.after(new Date()));

		Assert.assertEquals(clientId, jwtClaimsSet.getIssuer());
		Assert.assertNotNull(jwtClaimsSet.getJWTID());
		Assert.assertEquals(clientId, jwtClaimsSet.getSubject());
	}

	private static KeyPair _keyPair;
	private static TokenEndpoint _tokenEndpoint;

	@Autowired
	private ClientRegistrationRepository _clientRegistrationRepository;

	@Autowired
	private LiferayOAuth2AccessTokenManager _liferayOAuth2AccessTokenManager;

	@Autowired
	private WebClient _webClient;

}
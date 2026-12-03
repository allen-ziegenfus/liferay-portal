/**
 * SPDX-FileCopyrightText: (c) 2000 Liferay, Inc. https://liferay.com
 * SPDX-License-Identifier: LGPL-2.1-or-later OR LicenseRef-Liferay-DXP-EULA-2.0.0-2023-06
 */

package com.liferay.gradle.plugins.workspace.internal.client.extension;

import com.liferay.gradle.plugins.workspace.internal.util.StringUtil;
import com.liferay.gradle.util.hash.HashUtil;
import com.liferay.gradle.util.hash.HashValue;

import java.io.File;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

/**
 * Writes content-hashed copies of the files that frontend client extensions
 * reference by URL, so that each deployment gets new URLs that browsers and
 * CDNs can cache for a long time.
 *
 * @author Allen Ziegenfus
 */
public class ClientExtensionHashifier {

	public static Object getHashedValue(
		File staticDir, ClientExtension clientExtension, String key) {

		if (!_isHashified(clientExtension, key)) {
			return null;
		}

		Object value = clientExtension.typeSettings.get(key);

		if (!(value instanceof List)) {
			return _getHashedURL(staticDir, clientExtension, key, value);
		}

		List<Object> hashedValues = new ArrayList<>();

		boolean hashed = false;

		for (Object curValue : (List<?>)value) {
			String hashedURL = _getHashedURL(
				staticDir, clientExtension, key, curValue);

			if (hashedURL == null) {
				hashedValues.add(curValue);

				continue;
			}

			hashedValues.add(hashedURL);

			hashed = true;
		}

		if (!hashed) {
			return null;
		}

		return hashedValues;
	}

	public static List<String> getURLKeys(String type) {
		return _urlKeys.getOrDefault(type, Collections.emptyList());
	}

	public static void hashify(
		File staticDir, Collection<ClientExtension> clientExtensions) {

		if (!staticDir.isDirectory()) {
			return;
		}

		Set<File> files = new HashSet<>();
		Set<File> keptFiles = new HashSet<>();
		Set<File> unhashedFiles = new HashSet<>();

		for (ClientExtension clientExtension : clientExtensions) {
			for (Map.Entry<String, Object> entry :
					clientExtension.typeSettings.entrySet()) {

				Object value = entry.getValue();

				Collection<?> values = Collections.singletonList(value);

				if (value instanceof Collection) {
					values = (Collection<?>)value;
				}

				for (Object curValue : values) {
					if (_isHashified(clientExtension, entry.getKey())) {
						unhashedFiles.addAll(
							_getUnhashedFiles(staticDir, curValue));
					}

					String path = _getPath(curValue);

					if (path == null) {
						continue;
					}

					File file = _getCanonicalFile(new File(staticDir, path));

					if (!file.isFile()) {
						continue;
					}

					if (_isHashified(clientExtension, entry.getKey()) &&
						!_hashedFileNamePattern.matcher(
							file.getName()
						).matches()) {

						files.add(file);
					}
					else {
						keptFiles.add(file);
					}
				}
			}
		}

		for (File file : new ArrayList<>(files)) {
			String referencingFileName = _getReferencingFileName(
				file, staticDir);

			if (referencingFileName == null) {
				continue;
			}

			if (_logger.isWarnEnabled()) {
				_logger.warn(
					"Not hashing {} because {} references it by name. Hash " +
						"it in the bundler instead.",
					staticDir.toPath(
					).relativize(
						file.toPath()
					),
					referencingFileName);
			}

			files.remove(file);
			keptFiles.add(file);
		}

		Map<File, String> hashedFileNames = new HashMap<>();

		for (File file : files) {
			_hashify(file, staticDir, hashedFileNames, new HashSet<>());
		}

		unhashedFiles.addAll(hashedFileNames.keySet());

		for (File file : unhashedFiles) {
			if (keptFiles.contains(file)) {
				continue;
			}

			try {
				Files.delete(file.toPath());
			}
			catch (IOException ioException) {
				throw new GradleException(
					"Unable to delete " + file, ioException);
			}
		}
	}

	private static File _getCanonicalFile(File file) {
		try {
			return file.getCanonicalFile();
		}
		catch (IOException ioException) {
			throw new GradleException("Unable to resolve " + file, ioException);
		}
	}

	private static File[] _getHashedFiles(File file) {
		String fileName = file.getName();

		int extensionIndex = fileName.lastIndexOf('.');

		String baseName = fileName;

		String extension = "";

		if (extensionIndex > 0) {
			baseName = fileName.substring(0, extensionIndex);
			extension = fileName.substring(extensionIndex);
		}

		Pattern pattern = Pattern.compile(
			Pattern.quote(baseName) + "\\.[0-9a-f]{32,40}" +
				Pattern.quote(extension));

		File dir = file.getParentFile();

		File[] hashedFiles = dir.listFiles(
			hashedFile -> pattern.matcher(
				hashedFile.getName()
			).matches());

		if (hashedFiles == null) {
			return new File[0];
		}

		return hashedFiles;
	}

	private static String _getHashedURL(
		File staticDir, ClientExtension clientExtension, String key,
		Object value) {

		String path = _getPath(value);

		if (path == null) {
			return null;
		}

		File file = new File(staticDir, path);

		File[] hashedFiles = _getHashedFiles(file);

		if (hashedFiles.length == 0) {
			return null;
		}

		if (hashedFiles.length > 1) {
			throw new GradleException(
				StringUtil.concat(
					"Client extension ", clientExtension.id, " property ", key,
					" references ", path, ", which has more than one hashed ",
					"copy: ", Arrays.toString(hashedFiles)));
		}

		String url = (String)value;

		int slashIndex = path.lastIndexOf('/');

		return path.substring(0, slashIndex + 1) + hashedFiles[0].getName() +
			url.substring(path.length());
	}

	private static String _getPath(Object value) {
		if (!(value instanceof String)) {
			return null;
		}

		String url = (String)value;

		if (StringUtil.isBlank(url) || StringUtil.isUrl(url) ||
			url.startsWith("/") || url.contains(StringUtil.STAR)) {

			return null;
		}

		int index = url.indexOf('?');

		if (index != -1) {
			url = url.substring(0, index);
		}

		return url;
	}

	private static String _getReferencingFileName(File file, File staticDir) {
		String fileName = file.getName();

		if (!_jsFileNamePattern.matcher(
				fileName
			).matches()) {

			return null;
		}

		Pattern pattern = Pattern.compile(
			"[\"'`]([^\"'`\\s]*/)?" + Pattern.quote(fileName) +
				"([?#][^\"'`]*)?[\"'`]");

		Path staticDirPath = staticDir.toPath();

		String relativePath = StringUtil.normalizeFilePath(
			String.valueOf(staticDirPath.relativize(file.toPath())));

		try (Stream<Path> stream = Files.walk(staticDirPath)) {
			Path referencingPath = stream.filter(
				path ->
					Files.isRegularFile(path) &&
					!Objects.equals(_getCanonicalFile(path.toFile()), file) &&
					_textFileNamePattern.matcher(
						String.valueOf(path.getFileName())
					).matches() &&
					_references(
						path, pattern.matcher(_read(path)), file, relativePath)
			).findFirst(
			).orElse(
				null
			);

			if (referencingPath == null) {
				return null;
			}

			return String.valueOf(staticDirPath.relativize(referencingPath));
		}
		catch (IOException ioException) {
			throw new GradleException(
				"Unable to read " + staticDir, ioException);
		}
	}

	private static Set<File> _getUnhashedFiles(File staticDir, Object value) {
		if (!(value instanceof String)) {
			return Collections.emptySet();
		}

		String url = (String)value;

		if (StringUtil.isUrl(url) || !url.contains(StringUtil.STAR)) {
			return Collections.emptySet();
		}

		int index = url.indexOf('?');

		if (index != -1) {
			url = url.substring(0, index);
		}

		int slashIndex = url.lastIndexOf('/');

		String dirPath = url.substring(0, slashIndex + 1);

		File dir = new File(staticDir, dirPath);

		if (dirPath.contains(StringUtil.STAR) || !dir.isDirectory()) {
			return Collections.emptySet();
		}

		FileSystem fileSystem = FileSystems.getDefault();

		PathMatcher pathMatcher = fileSystem.getPathMatcher(
			"glob:" + url.substring(slashIndex + 1));

		Set<File> unhashedFiles = new HashSet<>();

		for (File file : Objects.requireNonNull(dir.listFiles())) {
			Matcher matcher = _hashedFileNamePattern.matcher(file.getName());

			if (!pathMatcher.matches(Paths.get(file.getName())) ||
				!matcher.matches()) {

				continue;
			}

			File unhashedFile = new File(
				dir, matcher.group(1) + Objects.toString(matcher.group(2), ""));

			if (!unhashedFile.isFile()) {
				continue;
			}

			unhashedFiles.add(_getCanonicalFile(unhashedFile));
		}

		return unhashedFiles;
	}

	private static String _hashify(
		File file, File staticDir, Map<File, String> hashedFileNames,
		Set<File> visitedFiles) {

		String hashedFileName = hashedFileNames.get(file);

		if (hashedFileName != null) {
			return hashedFileName;
		}

		visitedFiles.add(file);

		try {
			byte[] bytes = Files.readAllBytes(file.toPath());

			String fileName = file.getName();

			if (fileName.endsWith(".css")) {
				bytes = _hashifyCSSImports(
					new String(bytes, StandardCharsets.UTF_8), file, staticDir,
					hashedFileNames, visitedFiles
				).getBytes(
					StandardCharsets.UTF_8
				);
			}

			int extensionIndex = fileName.lastIndexOf('.');

			String baseName = fileName;
			String extension = "";

			if (extensionIndex > 0) {
				baseName = fileName.substring(0, extensionIndex);
				extension = fileName.substring(extensionIndex);
			}

			HashValue hashValue = HashUtil.sha1(bytes);

			hashedFileName =
				baseName + "." + hashValue.asHexString() + extension;

			Files.write(
				new File(
					file.getParentFile(), hashedFileName
				).toPath(),
				bytes);
		}
		catch (IOException ioException) {
			throw new GradleException("Unable to hashify " + file, ioException);
		}
		finally {
			visitedFiles.remove(file);
		}

		hashedFileNames.put(file, hashedFileName);

		return hashedFileName;
	}

	private static String _hashifyCSSImports(
			String css, File file, File staticDir,
			Map<File, String> hashedFileNames, Set<File> visitedFiles)
		throws IOException {

		Matcher matcher = _cssImportPattern.matcher(css);

		StringBuffer sb = new StringBuffer();

		while (matcher.find()) {
			String importURL = matcher.group(2);

			File importFile = _getCanonicalFile(
				new File(file.getParentFile(), importURL));

			if (StringUtil.isUrl(importURL) || importURL.startsWith("/") ||
				importURL.startsWith("data:") || !importFile.isFile() ||
				!_isInDir(importFile, staticDir) ||
				visitedFiles.contains(importFile)) {

				matcher.appendReplacement(
					sb, Matcher.quoteReplacement(matcher.group()));

				continue;
			}

			String hashedFileName = _hashify(
				importFile, staticDir, hashedFileNames, visitedFiles);

			int slashIndex = importURL.lastIndexOf('/');

			matcher.appendReplacement(
				sb,
				Matcher.quoteReplacement(
					matcher.group(1) + importURL.substring(0, slashIndex + 1) +
						hashedFileName + matcher.group(3)));
		}

		matcher.appendTail(sb);

		return sb.toString();
	}

	private static boolean _isHashified(
		ClientExtension clientExtension, String key) {

		if (Objects.equals(
				clientExtension.typeSettings.get("hashify"), Boolean.FALSE)) {

			return false;
		}

		List<String> keys = getURLKeys(clientExtension.type);

		return keys.contains(key);
	}

	private static boolean _isInDir(File file, File dir) throws IOException {
		Path path = file.toPath();

		Path dirPath = dir.toPath();

		return path.toRealPath(
		).startsWith(
			dirPath.toRealPath()
		);
	}

	private static String _read(Path path) {
		try {
			return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
		}
		catch (IOException ioException) {
			throw new GradleException("Unable to read " + path, ioException);
		}
	}

	private static boolean _references(
		Path path, Matcher matcher, File file, String relativePath) {

		while (matcher.find()) {
			String reference =
				Objects.toString(matcher.group(1), "") + file.getName();

			if (reference.startsWith("/") || reference.contains("://")) {
				if (reference.endsWith("/" + relativePath)) {
					return true;
				}

				continue;
			}

			Path parentPath = path.getParent();

			if (Objects.equals(
					_getCanonicalFile(
						parentPath.resolve(
							reference
						).toFile()),
					file)) {

				return true;
			}
		}

		return false;
	}

	private static final Logger _logger = Logging.getLogger(
		ClientExtensionHashifier.class);

	private static final Pattern _cssImportPattern = Pattern.compile(
		"(@import\\s+(?:url\\(\\s*)?['\"]?)([^'\")\\s;?#]+\\.css)([^;]*;)");
	private static final Pattern _hashedFileNamePattern = Pattern.compile(
		"(.+)\\.[0-9a-f]{32,40}(\\.[^.]+)?");
	private static final Pattern _jsFileNamePattern = Pattern.compile(
		".+\\.[cm]?js");
	private static final Pattern _textFileNamePattern = Pattern.compile(
		".+\\.([cm]?js|css|html?)");
	private static final Map<String, List<String>> _urlKeys =
		new HashMap<String, List<String>>() {
			{
				put("customElement", Arrays.asList("cssURLs", "urls"));
				put(
					"editorConfigContributor",
					Collections.singletonList("url"));
				put("fdsCellRenderer", Collections.singletonList("url"));
				put("fdsFilter", Collections.singletonList("url"));
				put("fdsVisualizationMode", Collections.singletonList("url"));
				put("globalCSS", Collections.singletonList("url"));
				put("globalJS", Collections.singletonList("url"));
				put("jsImportMapsEntry", Collections.singletonList("url"));
				put(
					"themeCSS",
					Arrays.asList(
						"clayRTLURL", "clayURL", "mainRTLURL", "mainURL"));
				put("themeFavicon", Collections.singletonList("url"));
				put("themeSpritemap", Collections.singletonList("url"));
			}
		};

}
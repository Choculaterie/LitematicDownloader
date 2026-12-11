package com.choculaterie.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Path;

public class DownloadSettings {
	private static final String CONFIG_FILE = "litematic-downloader-settings.json";
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static DownloadSettings INSTANCE;

	private JsonObject config;

	private DownloadSettings() {
		this.config = loadConfig();
		applyDefaults();
	}

	public static DownloadSettings getInstance() {
		if (INSTANCE == null) {
			INSTANCE = new DownloadSettings();
		}
		return INSTANCE;
	}

	private JsonObject loadConfig() {
		File configFile = getConfigFile();
		if (!configFile.exists()) {
			return new JsonObject();
		}
		try (FileReader reader = new FileReader(configFile)) {
			JsonObject json = GSON.fromJson(reader, JsonObject.class);
			return json != null ? json : new JsonObject();
		} catch (IOException e) {
			System.err.println("Failed to load settings: " + e.getMessage());
			return new JsonObject();
		}
	}

	private void applyDefaults() {
		setDefault("downloadPath", "schematics");
		setDefault("successToastsEnabled", false);
		setDefault("errorToastsEnabled", true);
		setDefault("infoToastsEnabled", false);
		setDefault("warningToastsEnabled", true);
		setDefault("sortOption", "newest");
		setDefault("itemsPerPage", 20);
		setDefault("tagFilter", "");
		setDefault("excludedVendors", "");
		setDefault("dismissedModMessageId", -1);
		setDefault("useChoculaterieAPI", false);
		setDefault("dismissedQuickShareLinks", "");
		setDefault("enabledPlugins", "");
		setDefault("promotionsEnabled", true);
	}

	private void setDefault(String key, Object value) {
		if (!config.has(key)) {
			if (value instanceof String) {
				config.addProperty(key, (String) value);
			} else if (value instanceof Number) {
				config.addProperty(key, (Number) value);
			} else if (value instanceof Boolean) {
				config.addProperty(key, (Boolean) value);
			}
		}
	}

	public String getDownloadPath() {
		return config.get("downloadPath").getAsString();
	}

	public String getAbsoluteDownloadPath() {
		Path gamePath = FabricLoader.getInstance().getGameDir();
		return gamePath.resolve(getDownloadPath()).toString();
	}

	public String getGameDirectory() {
		return FabricLoader.getInstance().getGameDir().toString();
	}

	private boolean isToastEnabled(String type) {
		return config.get(type + "ToastsEnabled").getAsBoolean();
	}

	public String getSortOption() {
		return config.get("sortOption").getAsString();
	}

	public int getItemsPerPage() {
		return config.get("itemsPerPage").getAsInt();
	}

	public String getTagFilter() {
		return config.get("tagFilter").getAsString();
	}

	public String getExcludedVendors() {
		return config.get("excludedVendors").getAsString();
	}

	public int getDismissedModMessageId() {
		return config.get("dismissedModMessageId").getAsInt();
	}

	private void set(String key, Object value) {
		if (value instanceof String) {
			config.addProperty(key, (String) value);
		} else if (value instanceof Number) {
			config.addProperty(key, (Number) value);
		} else if (value instanceof Boolean) {
			config.addProperty(key, (Boolean) value);
		}
		save();
	}

	public boolean isSuccessToastsEnabled() {
		return isToastEnabled("success");
	}

	public void setSuccessToastsEnabled(boolean enabled) {
		set("successToastsEnabled", enabled);
	}

	public boolean isErrorToastsEnabled() {
		return isToastEnabled("error");
	}

	public void setErrorToastsEnabled(boolean enabled) {
		set("errorToastsEnabled", enabled);
	}

	public boolean isInfoToastsEnabled() {
		return isToastEnabled("info");
	}

	public void setInfoToastsEnabled(boolean enabled) {
		set("infoToastsEnabled", enabled);
	}

	public boolean isWarningToastsEnabled() {
		return isToastEnabled("warning");
	}

	public void setWarningToastsEnabled(boolean enabled) {
		set("warningToastsEnabled", enabled);
	}

	public void setDownloadPath(String path) {
		set("downloadPath", path);
	}

	public void setSortOption(String sortOption) {
		set("sortOption", sortOption);
	}

	public void setItemsPerPage(int itemsPerPage) {
		set("itemsPerPage", itemsPerPage);
	}

	public void setTagFilter(String tagFilter) {
		set("tagFilter", tagFilter != null ? tagFilter : "");
	}

	public void setExcludedVendors(String excludedVendors) {
		set("excludedVendors", excludedVendors != null ? excludedVendors : "");
	}

	public void setDismissedModMessageId(int messageId) {
		set("dismissedModMessageId", messageId);
	}

	public boolean isUseChoculaterieAPI() {
		return config.get("useChoculaterieAPI").getAsBoolean();
	}

	public void setUseChoculaterieAPI(boolean enabled) {
		set("useChoculaterieAPI", enabled);
	}

	public boolean isQuickShareLinkDismissed(String url) {
		String dismissed = config.get("dismissedQuickShareLinks").getAsString();
		if (dismissed.isEmpty()) return false;
		for (String link : dismissed.split(",")) {
			if (link.equals(url)) return true;
		}
		return false;
	}

	public void dismissQuickShareLink(String url) {
		String dismissed = config.get("dismissedQuickShareLinks").getAsString();
		if (dismissed.isEmpty()) {
			set("dismissedQuickShareLinks", url);
		} else if (!isQuickShareLinkDismissed(url)) {
			set("dismissedQuickShareLinks", dismissed + "," + url);
		}
	}

	public boolean isPromotionsEnabled() {
		return config.get("promotionsEnabled").getAsBoolean();
	}

	public void setPromotionsEnabled(boolean enabled) {
		set("promotionsEnabled", enabled);
	}

	public String getEnabledPlugins() {
		return config.get("enabledPlugins").getAsString();
	}

	public void setEnabledPlugins(String ids) {
		set("enabledPlugins", ids != null ? ids : "");
	}

	private File getConfigFile() {
		Path configDir = FabricLoader.getInstance().getConfigDir();
		return configDir.resolve(CONFIG_FILE).toFile();
	}

	private void save() {
		try {
			File configFile = getConfigFile();
			File parentDir = configFile.getParentFile();
			if (parentDir != null && !parentDir.exists()) {
				if (!parentDir.mkdirs()) {
					System.err.println("Failed to create config directory");
					return;
				}
			}
			try (FileWriter writer = new FileWriter(configFile)) {
				GSON.toJson(config, writer);
			}
		} catch (IOException e) {
			System.err.println("Failed to save settings: " + e.getMessage());
		}
	}
}

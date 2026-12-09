package com.glamardor.voicesubtitles;

import com.glamardor.voicesubtitles.config.VoiceSubtitlesConfig;
import com.glamardor.voicesubtitles.gui.LivePreview;
import com.glamardor.voicesubtitles.hud.OverHeadSubtitles;
import com.glamardor.voicesubtitles.hud.ProgressOverlay;
import com.glamardor.voicesubtitles.hud.SubtitleHud;
import com.glamardor.voicesubtitles.speech.BundledAssets;
import com.glamardor.voicesubtitles.speech.CrashGuard;
import com.glamardor.voicesubtitles.speech.DownloadState;
import com.glamardor.voicesubtitles.speech.SpeechRecognition;
import com.glamardor.voicesubtitles.translate.Translation;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.MinecraftClient;

/**
 * Client entry point: loads the config, puts the subtitle feed on the HUD and
 * keeps the feed ticking.
 */
public class VoiceSubtitlesClient implements ClientModInitializer {

	@Override
	public void onInitializeClient() {
		VoiceSubtitlesConfig.get(); // load (and write defaults on first run)
		// Before anything is opened: reads what the last run was in the middle of
		// when it died, if it died.
		CrashGuard.init();

		HudElementRegistry.addLast(VoiceSubtitles.id("subtitle_feed"), context -> SubtitleHud.render(context, context.getRenderTickCounter()));
		OverHeadSubtitles.init();
		ChatSubtitles.register();

		ClientTickEvents.END_CLIENT_TICK.register(this::tick);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			if (client.player != null) {
				VoicechatSubtitlePlugin.setSelfId(client.player.getUuid());
			}
			SubtitleFeed.clear();
			SpeakerTracker.clear();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			SubtitleFeed.clear();
			SpeakerTracker.clear();
			// Leaving a server files whatever was still on screen; give the
			// writer a moment so none of it is lost if the game closes next.
			SubtitleLog.flush();
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			SubtitleFeed.clear();
			SubtitleLog.flush();
		});

		SubtitleLog.init();
		LogEvents.register();

		SubtitleCommands.register();
		Keybinds.register();
		registerMenuProgress();

		VoiceSubtitles.LOGGER.info("Voice Subtitles ready");
	}

	/**
	 * Draws the download bar over menus.
	 *
	 * <p>The first download starts as soon as the client is up, which is at the
	 * title screen, where there is no HUD to draw on. Only when there is no world
	 * loaded: in game the HUD already draws it, and doing both would stack two
	 * translucent plates on the same pixels.
	 */
	private void registerMenuProgress() {
		ScreenEvents.AFTER_INIT.register((client, screen, width, height) ->
				ScreenEvents.afterExtract(screen).register((rendered, context) -> {
					if (client.world == null && DownloadState.isActive()) {
						ProgressOverlay.render(context, client.textRenderer,
								context.getScaledWindowWidth() / 2,
								context.getScaledWindowHeight() - 12);
					}
				}));
	}

	/**
	 * Speech recognition starts on the first client tick, not at mod init: the
	 * game options – and with them the language the model is picked from – do
	 * not exist yet while entrypoints are running.
	 */
	private boolean speechStarted;

	private void tick(MinecraftClient client) {
		if (!speechStarted && client.options != null) {
			speechStarted = true;
			// The full build carries its engine and its model inside the jar;
			// they are put on disk before anything goes looking for them. The
			// ordinary build finds nothing there and starts straight away.
			BundledAssets.installThen(SpeechRecognition::init);
		}

		SubtitleFeed.tick();
		DistanceFade.tick();
		LivePreview.tick(client);
		Keybinds.tick(client);
		SubtitlePreview.tick(client);
		Translation.tick(client);
		if (client.world != null && client.world.getTime() % 100L == 0L) {
			SpeakerTracker.prune();
			// Models for languages nobody has spoken lately can go back to disk.
			SpeechRecognition.tick();
		}
	}
}

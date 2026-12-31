<!--
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 -->
<script lang="ts">
	import { sttStore } from '#lib/stt/store.svelte.ts';
	import { toast } from 'svelte-sonner';

	let {
		onTranscript,
		disabled = false,
		maxDurationSeconds = 300
	}: {
		onTranscript: (text: string) => void;
		disabled?: boolean;
		maxDurationSeconds?: number;
	} = $props();

	let canvas: HTMLCanvasElement | undefined = $state(undefined);
	let animationFrame: number | null = null;

	const sttState = $derived(sttStore.state);
	const isListening = $derived(sttState === 'listening');
	const isProcessing = $derived(sttState === 'processing' || sttState === 'requesting');
	let ready = $state(false);
	const label = $derived(
		isListening
			? 'Stop dictation'
			: sttState === 'requesting'
				? 'Cancel microphone request'
				: isProcessing
					? 'Cancel transcription'
					: 'Start dictation'
	);

	$effect(() => {
		if (sttState === 'error' && sttStore.errorMessage) {
			toast.error(sttStore.errorMessage);
		}
	});

	$effect(() => {
		return () => {
			if (sttStore.state !== 'idle') {
				sttStore.cancel();
			}
		};
	});

	$effect(() => {
		if (
			isListening &&
			sttStore.analyserNode &&
			canvas &&
			!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
		) {
			drawWaveform();
		}

		return () => {
			if (animationFrame !== null) {
				cancelAnimationFrame(animationFrame);
				animationFrame = null;
			}
		};
	});

	function resolveBarColor(): string {
		if (canvas) {
			const resolved = getComputedStyle(canvas).getPropertyValue('--color-interactive-destructive');
			if (resolved.trim()) return resolved.trim();
		}
		return '#e53935';
	}

	function drawWaveform() {
		if (!canvas || !sttStore.analyserNode) return;
		const ctx = canvas.getContext('2d');
		if (!ctx) return;

		const analyser = sttStore.analyserNode;
		const bufferLength = analyser.frequencyBinCount;
		const data = new Uint8Array(bufferLength);
		const width = canvas.width;
		const height = canvas.height;
		const barCount = 16;
		const barWidth = Math.floor(width / barCount) - 1;
		const step = Math.max(1, Math.floor(bufferLength / barCount));
		const barColor = resolveBarColor();

		function draw() {
			if (!ctx || !canvas || !sttStore.analyserNode) return;
			analyser.getByteFrequencyData(data);

			ctx.clearRect(0, 0, width, height);
			for (let i = 0; i < barCount; i++) {
				const value = data[i * step] / 255;
				const barHeight = Math.max(2, value * height * 0.9);
				const x = i * (barWidth + 1);
				const y = (height - barHeight) / 2;

				ctx.fillStyle = barColor;
				ctx.beginPath();
				ctx.roundRect(x, y, barWidth, barHeight, 1);
				ctx.fill();
			}

			animationFrame = requestAnimationFrame(draw);
		}

		draw();
	}

	function formatDuration(seconds: number): string {
		const m = Math.floor(seconds / 60);
		const s = Math.floor(seconds % 60);
		return `${m}:${s.toString().padStart(2, '0')}`;
	}

	function handleClick() {
		if (isProcessing) {
			sttStore.cancel();
			return;
		}
		ready = false;
		sttStore.toggle((text) => {
			ready = true;
			onTranscript(text);
		}, maxDurationSeconds);
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape' && (isListening || isProcessing)) {
			e.preventDefault();
			sttStore.cancel();
		}
	}
</script>

<svelte:window onkeydown={handleKeydown} onpagehide={() => sttStore.cancel()} />

<div class="mic-container" class:mic-active={isListening} class:mic-processing={isProcessing}>
	{#if isListening}
		<div class="mic-recording-strip">
			<div class="mic-waveform">
				<canvas bind:this={canvas} width="96" height="32" aria-hidden="true"></canvas>
			</div>
			<span class="mic-duration" aria-live="off">{formatDuration(sttStore.duration)}</span>
			{#if sttStore.silenceProgress > 0}
				<svg class="silence-arc" width="20" height="20" viewBox="0 0 20 20" aria-hidden="true">
					<circle
						cx="10"
						cy="10"
						r="8"
						fill="none"
						stroke="var(--color-border-default)"
						stroke-width="2"
					/>
					<circle
						cx="10"
						cy="10"
						r="8"
						fill="none"
						stroke="var(--color-interactive-destructive)"
						stroke-width="2"
						stroke-dasharray={2 * Math.PI * 8}
						stroke-dashoffset={2 * Math.PI * 8 * (1 - sttStore.silenceProgress)}
						transform="rotate(-90 10 10)"
					/>
				</svg>
			{/if}
		</div>
	{/if}

	{#if isListening}
		<button
			type="button"
			class="mic-btn"
			title="Discard recording"
			aria-label="Discard recording"
			onclick={() => sttStore.cancel()}
		>
			<svg
				width="16"
				height="16"
				viewBox="0 0 16 16"
				aria-hidden="true"
				stroke="currentColor"
				stroke-width="1.5"><path d="M3 3l10 10M13 3L3 13" /></svg
			>
		</button>
	{/if}
	<button
		type="button"
		class="mic-btn"
		class:mic-btn-active={isListening}
		class:mic-btn-processing={isProcessing}
		onclick={handleClick}
		disabled={disabled && !isListening && !isProcessing}
		aria-label={label}
		title={label}
	>
		{#if isProcessing}
			<svg
				class="mic-spinner"
				width="18"
				height="18"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<path d="M21 12a9 9 0 1 1-6.219-8.56" />
			</svg>
		{:else if isListening}
			<svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
				<rect x="6" y="6" width="12" height="12" rx="2" />
			</svg>
		{:else}
			<svg
				width="18"
				height="18"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z" />
				<path d="M19 10v2a7 7 0 0 1-14 0v-2" />
				<line x1="12" y1="19" x2="12" y2="22" />
			</svg>
		{/if}
	</button>
</div>

<div class="sr-only" aria-live="polite">
	{#if isListening}
		Recording audio. Press Escape to cancel.
	{:else if sttState === 'requesting'}
		Waiting for microphone access.
	{:else if isProcessing}
		Transcribing audio. Press Escape to cancel.
	{:else if ready}
		Transcript ready. Review your draft before sending.
	{/if}
</div>

<style>
	.mic-container {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.mic-recording-strip {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.mic-btn {
		position: relative;
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.mic-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-surface-sunken);
	}

	.mic-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.mic-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.mic-btn-active {
		color: var(--color-interactive-destructive);
		background: color-mix(in srgb, var(--color-interactive-destructive) 12%, transparent);
	}

	.mic-btn-active::after {
		content: '';
		position: absolute;
		inset: -3px;
		border-radius: var(--radius-full);
		border: 2px solid var(--color-interactive-destructive);
		opacity: 0.4;
		animation: recording-ring 2s ease-in-out infinite;
		will-change: transform, opacity;
	}

	.mic-btn-active:hover:not(:disabled) {
		color: var(--color-interactive-destructive-hover);
		background: color-mix(in srgb, var(--color-interactive-destructive) 18%, transparent);
	}

	.mic-btn-processing {
		color: var(--color-text-tertiary);
	}

	.mic-waveform {
		display: flex;
		align-items: center;
	}

	.mic-waveform canvas {
		display: block;
		border-radius: var(--radius-sm);
	}

	.mic-duration {
		font-size: var(--font-size-xs);
		font-variant-numeric: tabular-nums;
		color: var(--color-interactive-destructive);
		min-width: 2.5em;
		text-align: center;
	}

	.silence-arc {
		flex-shrink: 0;
	}

	.mic-spinner {
		animation: spin 1s linear infinite;
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	@keyframes recording-ring {
		0%,
		100% {
			transform: scale(1);
			opacity: 0.4;
		}
		50% {
			transform: scale(1.12);
			opacity: 0.1;
		}
	}

	@keyframes spin {
		to {
			transform: rotate(360deg);
		}
	}

	@media (max-width: 600px) {
		.mic-waveform {
			display: none;
		}
	}
	@media (prefers-reduced-motion: reduce) {
		.mic-waveform {
			display: none;
		}
		.mic-btn-active::after {
			animation: none;
		}
		.mic-spinner {
			animation: none;
		}
	}
</style>

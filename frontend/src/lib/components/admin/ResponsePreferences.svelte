<script lang="ts">
	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	let version = $state('absent');
	registerDraft(
		() => dirty,
		save,
		() => pending
	);

	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { toast } from 'svelte-sonner';
	import Button from '../Button.svelte';
	import ConfigHistory from './ConfigHistory.svelte';
	import PromptField from './PromptField.svelte';
	type Settings = {
		customInstructionsEnabled?: boolean;
		templates?: Record<string, Record<string, string> | string>;
	};
	const key = 'user-preferences';
	const labels: Record<string, string> = {
		'verbosity.concise': 'Concise answers',
		'verbosity.detailed': 'Detailed answers',
		'formality.casual': 'Casual tone',
		'formality.formal': 'Formal tone',
		'codeStyle.minimal': 'Minimal code',
		'codeStyle.verbose': 'Verbose code',
		language: 'Language fallback · include {language}'
	};
	let defaults = $state<Record<string, string>>({});
	let values = $state<Record<string, string>>({});
	let enabled = $state(true);
	let pending = $state(false);
	let error = $state('');
	let saved = $state<Settings>();
	const dirty = $derived(!!saved && baseline !== JSON.stringify([enabled, values]));
	let conflict = $state(false);
	function apply(settings: Settings) {
		const templates = settings.templates ?? {};
		enabled = settings.customInstructionsEnabled ?? true;
		for (const path of Object.keys(labels)) {
			const [group, field] = path.split('.');
			const item = templates[group];
			values[path] = typeof item === 'string' ? item : (item?.[field] ?? '');
		}
		saved = settings;
		conflict = false;
		baseline = JSON.stringify([enabled, values]);
	}
	async function load() {
		if (dirty || pending) return;
		pending = true;
		error = '';
		try {
			defaults = (await adminApi.promptDefaults()).preferences;
			if (!defaults?.language) throw new Error();
			const entry = await adminApi.getConfig<Settings>(key);
			version = entry.version ?? 'absent';
			apply(entry.value);
		} catch (e) {
			if (defaults?.language && e instanceof HttpError && e.status === 404) {
				version = 'absent';
				apply({});
			} else error = 'Could not load personalization settings.';
		} finally {
			pending = false;
		}
	}
	async function save(expectedVersion = version) {
		if (pending || !saved) return;
		if (values.language.trim() && !values.language.includes('{language}')) {
			toast.error('Include {language} in the language template.');
			return;
		}
		const templates: NonNullable<Settings['templates']> = {};
		for (const [path, text] of Object.entries(values)) {
			const [group, field] = path.split('.');
			if (!field) templates[group] = text.trim();
			else
				templates[group] = {
					...(templates[group] as Record<string, string>),
					[field]: text.trim()
				};
		}
		pending = true;
		try {
			const result = await adminApi.writeConfig<Settings>(key, {
				expectedVersion,
				value: { templates, customInstructionsEnabled: enabled }
			});
			version = result.version ?? 'absent';
			apply(result.value);
			toast.success('Personalization settings saved');
		} catch (err) {
			if (err instanceof HttpError && err.status === 409) conflict = true;
			else
				toast.error(err instanceof Error ? err.message : 'Could not save personalization settings');
		} finally {
			pending = false;
		}
	}
</script>

<details
	ontoggle={(event) => {
		if (event.currentTarget.open && !saved) void load();
	}}
>
	<summary>Personalization templates</summary>
	{#if error}<p role="alert">{error}</p>
		<Button size="sm" onclick={load}>Retry</Button>
	{:else if saved}
		<fieldset disabled={pending}>
			{#if conflict}
				<p role="alert">
					Personalization settings changed elsewhere. Your draft is unchanged. Review saved settings
					before replacing them.
				</p>
			{/if}
			<ConfigHistory section={key} {dirty} reload={load} saveReviewed={save} {version} />
			<label
				><input type="checkbox" bind:checked={enabled} /> Allow personal custom instructions</label
			>
			<p class="form-hint">
				These templates apply when a user selects the corresponding preference. Restore a default to
				follow future updates.
			</p>
			{#each Object.keys(labels) as path (path)}
				<PromptField
					id={'preference-' + path}
					label={labels[path]}
					builtin={defaults[path]}
					bind:value={values[path]}
				/>
			{/each}
			<Button size="sm" onclick={() => save()} disabled={pending}>Save personalization</Button>
		</fieldset>
	{:else if pending}<p role="status">Loading preferences…</p>{/if}
</details>

<style>
	fieldset {
		border: 0;
		min-width: 0;
		padding: var(--space-3) 0;
		display: grid;
		gap: var(--space-3);
	}
	summary {
		cursor: pointer;
		margin-top: var(--space-3);
	}
</style>

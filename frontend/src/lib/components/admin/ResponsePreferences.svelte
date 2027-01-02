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
		language: 'Language fallback'
	};
	let selected = $state('verbosity.concise');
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
			selected = 'language';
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
			<label class="allow"
				><input type="checkbox" bind:checked={enabled} /> Allow personal custom instructions</label
			>
			<p class="hint">
				Each template applies to its matching preference. Defaults follow server updates.
			</p>
			<div class="workspace">
				<div class="choices" role="group" aria-label="Templates">
					{#each Object.entries(labels) as [path, label] (path)}
						<button type="button" aria-pressed={selected === path} onclick={() => (selected = path)}
							>{label}
							{#if values[path]?.trim()}<span
									class="dot"
									title="Custom template"
									aria-label="Custom template"
									role="img"
								></span>{/if}
						</button>
					{/each}
				</div>
				<select aria-label="Choose template" bind:value={selected}>
					{#each Object.entries(labels) as [path, label] (path)}
						<option value={path}>{label}{values[path]?.trim() ? ' · Custom' : ''}</option>
					{/each}
				</select>
				<div class="editor">
					{#key selected}
						<PromptField
							id={'preference-' + selected}
							label={labels[selected]}
							builtin={defaults[selected]}
							bind:value={values[selected]}
							rows={8}
						/>
					{/key}
					{#if selected === 'language'}<p class="hint">
							Include <code>{'{language}'}</code> for the selected language.
						</p>{/if}
				</div>
			</div>
			<div class="footer">
				<span role="status">{dirty ? 'Unsaved changes' : ''}</span>
				<Button size="sm" onclick={() => save()} disabled={pending || !dirty}
					>Save personalization</Button
				>
			</div>
		</fieldset>
	{:else if pending}<p role="status">Loading preferences…</p>{/if}
</details>

<style>
	details {
		max-width: 50rem;
		margin-inline: auto;
		margin-top: var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-sm);
	}
	summary {
		cursor: pointer;
		font-weight: var(--font-weight-semibold);
		padding-block: var(--space-3);
	}
	fieldset {
		border: 0;
		min-width: 0;
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: var(--space-3);
		padding: 0;
	}
	.allow,
	.footer,
	button {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}
	.workspace {
		display: grid;
		grid-template-columns: 12rem minmax(0, 1fr);
		gap: var(--space-4);
	}
	.choices {
		display: grid;
		align-content: start;
		gap: var(--space-0_5);
		border-right: 1px solid var(--color-border-subtle);
		padding-right: var(--space-3);
	}
	button,
	select {
		padding: var(--space-2) var(--space-3);
		border-radius: var(--radius-md);
		color: var(--color-text-secondary);
		cursor: pointer;
	}
	button {
		justify-content: space-between;
		text-align: left;
	}
	button:hover {
		background: var(--color-state-hover-bg);
	}
	button[aria-pressed='true'] {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
		font-weight: var(--font-weight-medium);
	}
	.dot {
		width: 0.4rem;
		height: 0.4rem;
		border-radius: 50%;
		background: var(--color-accent);
	}
	select {
		display: none;
		border: 1px solid var(--color-border);
		background: var(--color-surface-elevated);
	}
	.hint,
	.footer {
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		line-height: var(--leading-relaxed);
		margin: 0;
	}
	.footer {
		flex-wrap: wrap;
		justify-content: space-between;
		padding-top: var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
	}
	@container (max-width:40rem) {
		.workspace {
			grid-template-columns: minmax(0, 1fr);
		}
		.choices {
			display: none;
		}
		select {
			display: block;
			width: 100%;
		}
	}
</style>

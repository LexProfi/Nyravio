<script lang="ts">
	let {
		id,
		label,
		builtin,
		rows = 5,
		value = $bindable('')
	}: {
		rows?: number;
		id: string;
		label: string;
		builtin?: string | null;
		value: string;
	} = $props();
	let expanded = $state(false);
</script>

<div class="prompt">
	<div class="heading">
		<label class="form-label" for={id}>{label}</label><span class:custom={!!value.trim()}
			>{value.trim() ? 'Custom' : 'Default'}</span
		>
	</div>
	<textarea
		{id}
		class="form-textarea"
		rows={expanded ? 16 : rows}
		value={value || builtin || ''}
		placeholder="No separate default prompt"
		oninput={(e) => {
			const text = e.currentTarget.value;
			value = text.trim() === builtin?.trim() ? '' : text;
		}}></textarea>
	<div class="tools">
		<button
			type="button"
			aria-controls={id}
			aria-expanded={expanded}
			onclick={() => (expanded = !expanded)}
			>{expanded ? 'Collapse editor' : 'Expand editor'}</button
		>
		{#if value}<button type="button" onclick={() => (value = '')}>Restore default</button>{/if}
	</div>
	{#if value && builtin}<details>
			<summary>View default</summary>
			<p>{builtin}</p>
		</details>{/if}
	{#if !builtin && id === 'bt-voice-prompt'}<p>
			No dedicated voice prompt. Reserved for voice integrations.
		</p>{/if}
</div>

<style>
	.prompt {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
	}
	.heading,
	.tools {
		display: flex;
		align-items: baseline;
		justify-content: space-between;
		gap: var(--space-2);
		flex-wrap: wrap;
	}
	label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}
	textarea {
		width: 100%;
		resize: vertical;
		min-height: 5rem;
		max-height: 60dvh;
		padding: var(--space-3);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font: inherit;
		font-size: var(--font-size-sm);
		line-height: var(--leading-relaxed);
		overflow-wrap: anywhere;
	}
	textarea:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}
	button,
	summary {
		cursor: pointer;
		min-height: 1.75rem;
	}
	.custom,
	button:hover,
	summary:hover {
		color: var(--color-accent-emphasis);
	}
	button:hover,
	summary:hover {
		text-decoration: underline;
	}
	p {
		white-space: pre-wrap;
		overflow-wrap: anywhere;
		max-height: 15rem;
		overflow: auto;
		line-height: var(--leading-relaxed);
		padding: var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
	}
</style>

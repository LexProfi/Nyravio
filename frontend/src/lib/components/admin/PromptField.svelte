<script lang="ts">
	let {
		id,
		label,
		builtin,
		value = $bindable('')
	}: {
		id: string;
		label: string;
		builtin?: string | null;
		value: string;
	} = $props();
</script>

<div class="form-row">
	<label class="form-label" for={id}>{label}</label>
	<textarea
		{id}
		class="form-textarea"
		rows="5"
		value={value || builtin || ''}
		placeholder="No separate default prompt"
		oninput={(e) => {
			const text = e.currentTarget.value;
			value = text.trim() === builtin?.trim() ? '' : text;
		}}></textarea>
	<div class="form-row-meta">
		<span class="form-hint">{value.trim() ? 'Custom' : 'Default'}</span>
		{#if value}
			<button type="button" class="form-hint" onclick={() => (value = '')}>Restore default</button>
		{/if}
	</div>
	{#if value && builtin}<details class="form-hint">
			<summary>View default</summary>
			<p style="white-space:pre-wrap">{builtin}</p>
		</details>{/if}
	{#if !builtin && id === 'bt-voice-prompt'}<p class="form-hint">
			No dedicated voice prompt. Reserved for voice integrations.
		</p>{/if}
</div>

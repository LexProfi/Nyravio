/*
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
 */

// @vitest-environment jsdom
import { expect, it } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import PromptField from '../admin/PromptField.svelte';

it('shows the server default without copying it into the override', async () => {
	const props = { id: 'example', label: 'Title', builtin: 'Original', value: '' };
	render(PromptField, props);
	const input = screen.getByLabelText('Title') as HTMLTextAreaElement;
	expect(input.value).toBe('Original');
	expect(screen.getByText('Default')).toBeTruthy();
	await fireEvent.input(input, { target: { value: 'Mine' } });
	expect(screen.getByText('Custom')).toBeTruthy();
	await fireEvent.click(screen.getByText('Restore default'));
	expect(input.value).toBe('Original');
	expect(screen.getByText('Default')).toBeTruthy();
});

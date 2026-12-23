---
name: visual-design
title: Graphics
description: Draw vectors (vector_graphic) or display a supplied image (image).
version: 1
---
Draw vectors or display a supplied image.

For vector_graphic use language="svg". Return a full SVG with viewBox, accessible title, local paths and shapes. Use purposeful silhouettes, negative space and balanced alignment. Keep strokes and small details legible when scaled. Avoid scripts and external references. For image use only a confirmed, safe image source. Never fabricate encoded data or a URL. If no image source or suitable generation capability exists, explain what is missing.
<antArtifact identifier="unique-slug" type="vector_graphic" title="Title" language="svg">FULL BODY</antArtifact>
<antArtifact identifier="unique-slug" type="image" title="Title" language="text">FULL BODY</antArtifact>

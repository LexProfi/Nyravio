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
package ai.evacortex.nyravio.federation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** A local IdP signing responses independently of the application's OpenSAML parser. */
final class SamlResponseFixture {
    private final KeyPair keys;
    final String certificate;

    SamlResponseFixture() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        var issuer = new X500Name("CN=Test IdP");
        var now = Instant.now();
        var cert = new JcaX509v3CertificateBuilder(issuer, BigInteger.ONE,
                Date.from(now.minusSeconds(3600)), Date.from(now.plusSeconds(3600)),
                issuer, keys.getPublic()).build(new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate()));
        certificate = "-----BEGIN CERTIFICATE-----\n" + Base64.getEncoder().encodeToString(cert.getEncoded())
                + "\n-----END CERTIFICATE-----";
    }

    String response(String requestId, Instant expires, Instant confirmationExpires) throws Exception {
        String xml = """
                <p:Response xmlns:p="urn:oasis:names:tc:SAML:2.0:protocol"
                    xmlns:s="urn:oasis:names:tc:SAML:2.0:assertion"
                    ID="_response" Version="2.0" IssueInstant="%1$s" InResponseTo="%2$s">
                  <s:Issuer>https://idp.example.test</s:Issuer>
                  <p:Status><p:StatusCode Value="urn:oasis:names:tc:SAML:2.0:status:Success"/></p:Status>
                  <s:Assertion ID="_assertion" Version="2.0" IssueInstant="%1$s">
                    <s:Issuer>https://idp.example.test</s:Issuer>
                    <s:Subject>
                      <s:NameID>alex@example.test</s:NameID>
                      <s:SubjectConfirmation Method="urn:oasis:names:tc:SAML:2.0:cm:bearer">
                        <s:SubjectConfirmationData InResponseTo="%2$s" NotOnOrAfter="%4$s"/>
                      </s:SubjectConfirmation>
                    </s:Subject>
                    <s:Conditions NotOnOrAfter="%3$s">
                      <s:AudienceRestriction><s:Audience>workspace</s:Audience></s:AudienceRestriction>
                    </s:Conditions>
                    <s:AuthnStatement AuthnInstant="%1$s" SessionIndex="idp-session">
                      <s:AuthnContext><s:AuthnContextClassRef>urn:oasis:names:tc:SAML:2.0:ac:classes:Password</s:AuthnContextClassRef></s:AuthnContext>
                    </s:AuthnStatement>
                    <s:AttributeStatement>
                      <s:Attribute Name="display"><s:AttributeValue>Alex</s:AttributeValue></s:Attribute>
                    </s:AttributeStatement>
                  </s:Assertion>
                </p:Response>
                """.formatted(Instant.now(), requestId, expires, confirmationExpires);
        var parser = DocumentBuilderFactory.newDefaultNSInstance();
        parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var doc = parser.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        var root = doc.getDocumentElement();
        root.setIdAttribute("ID", true);
        var signatures = XMLSignatureFactory.getInstance("DOM");
        var reference = signatures.newReference("#_response", signatures.newDigestMethod(DigestMethod.SHA256, null),
                List.of(signatures.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null),
                        signatures.newTransform(CanonicalizationMethod.EXCLUSIVE, (TransformParameterSpec) null)),
                null, null);
        var info = signatures.newSignedInfo(
                signatures.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null),
                signatures.newSignatureMethod(SignatureMethod.RSA_SHA256, null), List.of(reference));
        var context = new DOMSignContext(keys.getPrivate(), root, root.getElementsByTagName("p:Status").item(0));
        context.setDefaultNamespacePrefix("ds");
        signatures.newXMLSignature(info, null).sign(context);
        var bytes = new ByteArrayOutputStream();
        TransformerFactory.newDefaultInstance().newTransformer().transform(new DOMSource(doc), new StreamResult(bytes));
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }
}

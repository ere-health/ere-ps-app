<?xml version="1.0" encoding="UTF-8"?>
<!--
    "Ausdruck zur Einlösung Ihrer Verordnung: E-Rezept"

    Implements chapter 6.2 of the KBV "Technische Anlage zur elektronischen Arzneimittelverordnung (e16A)",
    version 1.77 (P6-21 ... P6-32). The fixed texts, frames and their positions come from the official
    KBV template "Vorlage_eRezept_Patientenausdruck_07_2026" which is used as page background
    (img/patientenausdruck-vorlage-07-2026.svg). All positions below are in pt and were measured in that template.
-->
<xsl:stylesheet version="3.0"
                xmlns:fhir="http://hl7.org/fhir"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:fo="http://www.w3.org/1999/XSL/Format"
                xmlns:pdf="http://xmlgraphics.apache.org/fop/extensions/pdf"
                xmlns:barcode="http://barcode4j.krysalis.org/ns"
                xmlns:ere="https://ere.health/xslt"
                exclude-result-prefixes="fhir xs ere">

    <xsl:param name="bundleFileUrl"/>
    <!-- P6-23 (3): A5 or A4. On A4 the printout keeps its A5 size and is placed in the upper half of the sheet. -->
    <xsl:param name="paperFormat" select="'A5'"/>

    <!-- P6-22: at most four prescriptions on one printout -->
    <xsl:variable name="PRESCRIPTIONS_PER_PRINTOUT" select="4"/>
    <!-- P6-32: 12 pt by default, scaled down to at least 10 pt -->
    <xsl:variable name="FONT_SIZES" select="(12, 11, 10)"/>
    <xsl:variable name="TEXT_SHORTENED" select="'&#x2026;TEXT GEK&#xDC;RZT'"/>
    <xsl:variable name="ZERO_WIDTH_SPACE" select="'&#x200B;'"/>

    <xsl:variable name="URL_MULTIPLE_PRESCRIPTION" select="'https://fhir.kbv.de/StructureDefinition/KBV_EX_ERP_Multiple_Prescription'"/>
    <xsl:variable name="URL_RENDERED_DOSAGE" select="'http://hl7.org/fhir/5.0/StructureDefinition/extension-MedicationRequest.renderedDosageInstruction'"/>
    <xsl:variable name="URL_PACKAGING_SIZE" select="'https://fhir.kbv.de/StructureDefinition/KBV_EX_ERP_Medication_PackagingSize'"/>
    <xsl:variable name="URL_INGREDIENT_AMOUNT" select="'https://fhir.kbv.de/StructureDefinition/KBV_EX_ERP_Medication_Ingredient_Amount'"/>
    <xsl:variable name="URL_NORMGROESSE" select="'http://fhir.de/StructureDefinition/normgroesse'"/>

    <!-- ======================================================================================== -->
    <!-- text helpers                                                                             -->
    <!-- ======================================================================================== -->

    <!-- joins the non empty values with a single blank -->
    <xsl:function name="ere:join" as="xs:string">
        <xsl:param name="values" as="xs:string*"/>
        <xsl:sequence select="string-join(for $value in $values return normalize-space($value)[. != ''], ' ')"/>
    </xsl:function>

    <!-- TT.MM.JJJJ; incomplete dates (e.g. a year of birth only) are printed as they are -->
    <xsl:function name="ere:date" as="xs:string">
        <xsl:param name="value" as="xs:string?"/>
        <xsl:variable name="date" select="substring(string($value), 1, 10)"/>
        <xsl:sequence select="if (matches($date, '^\d{4}-\d{2}-\d{2}$'))
                              then concat(substring($date, 9, 2), '.', substring($date, 6, 2), '.', substring($date, 1, 4))
                              else if (matches($date, '^\d{4}-\d{2}$'))
                              then concat(substring($date, 6, 2), '.', substring($date, 1, 4))
                              else $date"/>
    </xsl:function>

    <!-- number of characters of the monospaced font that fit into the given width -->
    <xsl:function name="ere:charsPerLine" as="xs:integer">
        <xsl:param name="width" as="xs:double"/>
        <xsl:param name="fontSize" as="xs:double"/>
        <xsl:sequence select="xs:integer(floor($width div ($fontSize * 0.6)))"/>
    </xsl:function>

    <!-- number of lines one paragraph needs when it is wrapped at blanks (words longer than a line are split) -->
    <xsl:function name="ere:wrappedLines" as="xs:integer">
        <xsl:param name="text" as="xs:string?"/>
        <xsl:param name="charsPerLine" as="xs:integer"/>
        <xsl:iterate select="tokenize(normalize-space($text), ' ')[. != '']">
            <xsl:param name="lines" as="xs:integer" select="1"/>
            <xsl:param name="column" as="xs:integer" select="0"/>
            <xsl:on-completion>
                <xsl:sequence select="$lines"/>
            </xsl:on-completion>
            <xsl:variable name="length" select="string-length(.)"/>
            <xsl:choose>
                <xsl:when test="$column = 0 and $length le $charsPerLine">
                    <xsl:next-iteration>
                        <xsl:with-param name="column" select="$length"/>
                    </xsl:next-iteration>
                </xsl:when>
                <xsl:when test="$column gt 0 and $column + 1 + $length le $charsPerLine">
                    <xsl:next-iteration>
                        <xsl:with-param name="column" select="$column + 1 + $length"/>
                    </xsl:next-iteration>
                </xsl:when>
                <xsl:otherwise>
                    <!-- the word starts a new line and may itself need several lines -->
                    <xsl:next-iteration>
                        <xsl:with-param name="lines" select="$lines + (if ($column gt 0) then 1 else 0) + (($length - 1) idiv $charsPerLine)"/>
                        <xsl:with-param name="column" select="(($length - 1) mod $charsPerLine) + 1"/>
                    </xsl:next-iteration>
                </xsl:otherwise>
            </xsl:choose>
        </xsl:iterate>
    </xsl:function>

    <!-- number of lines of several paragraphs, empty paragraphs are not printed -->
    <xsl:function name="ere:lines" as="xs:integer">
        <xsl:param name="paragraphs" as="xs:string*"/>
        <xsl:param name="charsPerLine" as="xs:integer"/>
        <xsl:sequence select="xs:integer(sum(for $paragraph in $paragraphs[normalize-space(.) != ''] return ere:wrappedLines($paragraph, $charsPerLine)))"/>
    </xsl:function>

    <!-- the largest allowed font size with which the paragraphs fit into the area, 0 if they do not fit at all -->
    <xsl:function name="ere:fontSize" as="xs:integer">
        <xsl:param name="paragraphs" as="xs:string*"/>
        <xsl:param name="width" as="xs:double"/>
        <xsl:param name="height" as="xs:double"/>
        <xsl:sequence select="(for $size in $FONT_SIZES
                               return $size[ere:lines($paragraphs, ere:charsPerLine($width, $size)) * $size le $height], 0)[1]"/>
    </xsl:function>

    <!-- lets words break that are longer than one line (e.g. e-mail addresses) -->
    <xsl:function name="ere:breakable" as="xs:string">
        <xsl:param name="text" as="xs:string?"/>
        <xsl:param name="charsPerLine" as="xs:integer"/>
        <xsl:sequence select="string-join(
            for $word in tokenize(normalize-space($text), ' ')
            return if (string-length($word) le $charsPerLine) then $word
                   else string-join(for $start in (0 to (string-length($word) - 1) idiv $charsPerLine)
                                    return substring($word, $start * $charsPerLine + 1, $charsPerLine), $ZERO_WIDTH_SPACE),
            ' ')"/>
    </xsl:function>

    <!-- shortens a text to the given number of lines, P6-27 (3b): a shortened dosage ends with "…TEXT GEKÜRZT" -->
    <xsl:function name="ere:shorten" as="xs:string">
        <xsl:param name="text" as="xs:string"/>
        <xsl:param name="charsPerLine" as="xs:integer"/>
        <xsl:param name="lines" as="xs:integer"/>
        <xsl:param name="length" as="xs:integer"/>
        <xsl:variable name="shortened" select="concat(replace(substring($text, 1, $length), '\s+$', ''), $TEXT_SHORTENED)"/>
        <xsl:sequence select="if ($lines lt 1) then ''
                              else if ($length le 0 or ere:wrappedLines($shortened, $charsPerLine) le $lines) then $shortened
                              else ere:shorten($text, $charsPerLine, $lines, $length - 3)"/>
    </xsl:function>

    <!-- ======================================================================================== -->
    <!-- access to the FHIR bundle                                                                -->
    <!-- ======================================================================================== -->

    <xsl:function name="ere:resources" as="element()*">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:sequence select="$bundle/fhir:Bundle/fhir:entry/fhir:resource/*"/>
    </xsl:function>

    <!-- the resource a reference like "Practitioner/123" or "urn:uuid:123" points to -->
    <xsl:function name="ere:resolve" as="element()?">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:param name="reference" as="xs:string?"/>
        <xsl:variable name="id" select="tokenize(replace(string($reference), '^urn:uuid:', ''), '/')[last()]"/>
        <xsl:sequence select="(ere:resources($bundle)[fhir:id/@value = $id])[1]"/>
    </xsl:function>

    <xsl:function name="ere:isErp" as="xs:boolean">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:sequence select="exists($bundle/fhir:Bundle/fhir:meta/fhir:profile[contains(@value, 'KBV_PR_ERP_Bundle')])"/>
    </xsl:function>

    <xsl:function name="ere:authoredOn" as="xs:string">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:sequence select="substring(string((ere:resources($bundle)[self::fhir:MedicationRequest or self::fhir:DeviceRequest]/fhir:authoredOn/@value)[1]), 1, 10)"/>
    </xsl:function>

    <xsl:function name="ere:insurantId" as="xs:string">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:variable name="identifiers" select="ere:resources($bundle)[self::fhir:Patient]/fhir:identifier"/>
        <xsl:sequence select="string(($identifiers[fhir:type/fhir:coding/fhir:code/@value = ('KVZ10', 'GKV', 'PKV')]/fhir:value/@value,
                                      $identifiers/fhir:value/@value)[1])"/>
    </xsl:function>

    <!-- P6-22 (4): only prescriptions of one insurant are printed on one printout -->
    <xsl:function name="ere:patientKey" as="xs:string">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:variable name="patient" select="ere:resources($bundle)[self::fhir:Patient][1]"/>
        <xsl:sequence select="string-join((ere:insurantId($bundle), $patient/fhir:name[1]/fhir:family/@value,
                                           $patient/fhir:name[1]/fhir:given/@value, $patient/fhir:birthDate/@value), '|')"/>
    </xsl:function>

    <xsl:function name="ere:multiplePrescription" as="element()?">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:sequence select="(ere:resources($bundle)[self::fhir:MedicationRequest]/fhir:extension[@url = $URL_MULTIPLE_PRESCRIPTION]
                               [fhir:extension[@url = 'Kennzeichen']/fhir:valueBoolean/@value = 'true'])[1]"/>
    </xsl:function>

    <!-- parts of one multiple prescription share their ID, older versions have no ID -->
    <xsl:function name="ere:multiplePrescriptionKey" as="xs:string">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:variable name="extension" select="ere:multiplePrescription($bundle)"/>
        <xsl:sequence select="if (empty($extension)) then ''
                              else concat('MVO|', $extension/fhir:extension[@url = 'ID']/fhir:valueIdentifier/fhir:value/@value, '|',
                                          $extension/fhir:extension[@url = 'Nummerierung']/fhir:valueRatio/fhir:denominator/fhir:value/@value)"/>
    </xsl:function>

    <xsl:function name="ere:multiplePrescriptionPart" as="xs:double">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:variable name="part" select="number(ere:multiplePrescription($bundle)/fhir:extension[@url = 'Nummerierung']/fhir:valueRatio/fhir:numerator/fhir:value/@value)"/>
        <xsl:sequence select="if ($part = $part) then $part else 0"/>
    </xsl:function>

    <!-- {"urls":["Task/<id>/$accept?ac=<access code>", ...]}, see gemSpec_DM_eRp chapter 2.3 -->
    <xsl:function name="ere:token" as="xs:string">
        <xsl:param name="bundles" as="element(fhir:bundle)*"/>
        <xsl:sequence select="concat('{&quot;urls&quot;:[',
            string-join(for $bundle in $bundles
                        return concat('&quot;Task/', $bundle/fhir:Bundle/fhir:identifier/fhir:value/@value, '/$accept?ac=', normalize-space($bundle/fhir:accessCode), '&quot;'), ','),
            ']}')"/>
    </xsl:function>

    <!-- P6-24 / P6-25: Titel, Vorname, Namenszusatz, Vorsatzwort, Nachname -->
    <xsl:function name="ere:fullName" as="xs:string">
        <xsl:param name="name" as="element()?"/>
        <xsl:variable name="family" select="$name/fhir:family"/>
        <xsl:variable name="ownName" select="$family/fhir:extension[@url = 'http://hl7.org/fhir/StructureDefinition/humanname-own-name']/fhir:valueString/@value"/>
        <xsl:sequence select="ere:join((
            string-join($name/fhir:prefix/@value, ' '),
            string-join($name/fhir:given/@value, ' '),
            if (exists($ownName))
            then ($family/fhir:extension[@url = 'http://fhir.de/StructureDefinition/humanname-namenszusatz']/fhir:valueString/@value,
                  $family/fhir:extension[@url = 'http://hl7.org/fhir/StructureDefinition/humanname-own-prefix']/fhir:valueString/@value,
                  $ownName)
            else $family/@value))"/>
    </xsl:function>

    <!-- the part of the name that must not be shortened: Vorname and Nachname -->
    <xsl:function name="ere:shortName" as="xs:string">
        <xsl:param name="name" as="element()?"/>
        <xsl:variable name="family" select="$name/fhir:family"/>
        <xsl:sequence select="ere:join((string-join($name/fhir:given/@value, ' '),
            ($family/fhir:extension[@url = 'http://hl7.org/fhir/StructureDefinition/humanname-own-name']/fhir:valueString/@value, $family/@value)[1]))"/>
    </xsl:function>

    <xsl:function name="ere:dosage" as="xs:string">
        <xsl:param name="medicationRequest" as="element()?"/>
        <!-- P6-27 (2): a structured dosage is printed as its generated text (renderedDosageInstruction) -->
        <xsl:sequence select="normalize-space(string((
            $medicationRequest/fhir:extension[@url = $URL_RENDERED_DOSAGE]/fhir:valueMarkdown/@value,
            $medicationRequest/fhir:dosageInstruction/fhir:text/@value,
            $medicationRequest/fhir:dosageInstruction/fhir:patientInstruction/@value)[normalize-space(.) != ''][1]))"/>
    </xsl:function>

    <!-- "100 Stück N3": Packungsgröße nach abgeteilter Menge, Einheit, Packungsgröße nach N-Bezeichnung -->
    <xsl:function name="ere:packaging" as="xs:string">
        <xsl:param name="medication" as="element()?"/>
        <xsl:variable name="numerator" select="$medication/fhir:amount/fhir:numerator"/>
        <xsl:variable name="size" select="string(($numerator/fhir:extension[@url = $URL_PACKAGING_SIZE]/fhir:valueString/@value, $numerator/fhir:value/@value)[1])"/>
        <xsl:sequence select="ere:join((if ($size != '' and $size != '0') then ($size, string($numerator/fhir:unit/@value)) else (),
                                        string($medication/fhir:extension[@url = $URL_NORMGROESSE]/fhir:valueCode/@value)))"/>
    </xsl:function>

    <!-- "Ramipril 5 mg/1 Stück": Wirkstoffname, Wirkstärke (Wirkstoffmenge / Bezugsmenge) -->
    <xsl:function name="ere:ingredient" as="xs:string">
        <xsl:param name="ingredient" as="element()"/>
        <xsl:variable name="strength" select="$ingredient/fhir:strength"/>
        <xsl:variable name="amount" select="ere:join((string(($strength/fhir:numerator/fhir:value/@value, $strength/fhir:extension[@url = $URL_INGREDIENT_AMOUNT]/fhir:valueString/@value)[1]),
                                                      string($strength/fhir:numerator/fhir:unit/@value)))"/>
        <xsl:variable name="reference" select="if (normalize-space($strength/fhir:denominator/fhir:unit/@value) != '')
                                               then ere:join((string($strength/fhir:denominator/fhir:value/@value), string($strength/fhir:denominator/fhir:unit/@value)))
                                               else ''"/>
        <xsl:sequence select="ere:join((string($ingredient/fhir:itemCodeableConcept/fhir:text/@value),
                                        string-join(($amount, $reference)[. != ''], '/')))"/>
    </xsl:function>

    <!-- K6-28: "(A 1 mg + B 2 mg) " or "(A 1 mg +…) " if there is not enough space for all ingredients -->
    <xsl:function name="ere:ingredients" as="xs:string">
        <xsl:param name="medication" as="element()"/>
        <xsl:param name="count" as="xs:integer"/>
        <xsl:variable name="ingredients" select="$medication/fhir:ingredient"/>
        <xsl:variable name="text" select="concat(string-join(for $ingredient in $ingredients[position() le $count] return ere:ingredient($ingredient), ' + '),
                                                 if ($count lt count($ingredients)) then ' +&#x2026;' else '')"/>
        <xsl:sequence select="if (count($ingredients) gt 1) then concat('(', $text, ')') else $text"/>
    </xsl:function>

    <!-- ======================================================================================== -->
    <!-- the prescription information next to a 2D code, P6-27, K6-28, K6-29, P6-30               -->
    <!-- returns <line bold=".." dosage="..">text</line> elements                                 -->
    <!-- ======================================================================================== -->

    <xsl:template name="prescriptionLines">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <!-- number of ingredients of an ingredient prescription to print -->
        <xsl:param name="ingredientCount" as="xs:integer" select="999"/>
        <xsl:variable name="medicationRequest" select="ere:resources($bundle)[self::fhir:MedicationRequest][1]"/>
        <xsl:variable name="referenced" select="ere:resolve($bundle, $medicationRequest/fhir:medicationReference/fhir:reference/@value)"/>
        <xsl:variable name="medication" select="($referenced[self::fhir:Medication], ere:resources($bundle)[self::fhir:Medication])[1]"/>
        <xsl:variable name="profile" select="string($medication/fhir:meta/fhir:profile[1]/@value)"/>
        <xsl:variable name="type" select="string(($medication/fhir:code/fhir:coding[contains(fhir:system/@value, 'KBV_CS_ERP_Medication_Type')]/fhir:code/@value)[1])"/>
        <xsl:variable name="category" select="string(($medication/fhir:extension[contains(@url, 'KBV_EX_ERP_Medication_Category')]/fhir:valueCoding/fhir:code/@value)[1])"/>
        <xsl:variable name="quantity" select="concat($medicationRequest/fhir:dispenseRequest/fhir:quantity/fhir:value/@value, 'x')"/>
        <xsl:variable name="multiple" select="ere:multiplePrescription($bundle)"/>
        <xsl:variable name="packaging" select="ere:packaging($medication)"/>
        <xsl:variable name="form" select="normalize-space($medication/fhir:form/fhir:text/@value)"/>
        <xsl:variable name="dosage" select="ere:dosage($medicationRequest)"/>

        <xsl:if test="$category = '01'">
            <line>BtM-Rezept</line>
        </xsl:if>
        <xsl:if test="$category = '02'">
            <line>T-Rezept</line>
        </xsl:if>
        <xsl:if test="exists($multiple)">
            <line>
                <xsl:value-of select="concat('Teil ', $multiple/fhir:extension[@url = 'Nummerierung']/fhir:valueRatio/fhir:numerator/fhir:value/@value,
                                             ' von ', $multiple/fhir:extension[@url = 'Nummerierung']/fhir:valueRatio/fhir:denominator/fhir:value/@value,
                                             ' ab ', ere:date($multiple/fhir:extension[@url = 'Zeitraum']/fhir:valuePeriod/fhir:start/@value))"/>
            </line>
        </xsl:if>
        <xsl:choose>
            <!-- K6-29 Rezepturverordnung -->
            <xsl:when test="contains($profile, 'KBV_PR_ERP_Medication_Compounding') or $type = 'rezeptur'">
                <line>Rezeptur</line>
                <line bold="true">
                    <xsl:value-of select="ere:join(($quantity, string($medication/fhir:code/fhir:text/@value)))"/>
                </line>
                <line bold="true">
                    <xsl:value-of select="ere:packaging($medication)"/>
                </line>
                <line bold="true">
                    <xsl:value-of select="$form"/>
                </line>
                <line dosage="true">
                    <xsl:value-of select="$dosage"/>
                </line>
            </xsl:when>
            <!-- P6-30 Freitextverordnung -->
            <xsl:when test="contains($profile, 'KBV_PR_ERP_Medication_FreeText') or $type = 'freitext'">
                <line>Freitextverordnung</line>
                <line bold="true">
                    <xsl:value-of select="ere:join(($quantity, string($medication/fhir:code/fhir:text/@value)))"/>
                </line>
                <line dosage="true">
                    <xsl:value-of select="$dosage"/>
                </line>
            </xsl:when>
            <!-- K6-28 Wirkstoffverordnung -->
            <xsl:when test="contains($profile, 'KBV_PR_ERP_Medication_Ingredient') or $type = 'wirkstoff'">
                <line bold="true">
                    <xsl:value-of select="ere:join(($quantity,
                        ere:ingredients($medication, min(($ingredientCount, count($medication/fhir:ingredient)))),
                        string-join(($form, $packaging)[. != ''], ' / ')))"/>
                </line>
                <line dosage="true">
                    <xsl:value-of select="$dosage"/>
                </line>
            </xsl:when>
            <!-- P6-27 PZN-bezogene Verordnung -->
            <xsl:otherwise>
                <!-- the packaging may be left out if the trade name already contains it -->
                <xsl:variable name="tradeName" select="normalize-space($medication/fhir:code/fhir:text/@value)"/>
                <xsl:variable name="normSize" select="string($medication/fhir:extension[@url = $URL_NORMGROESSE]/fhir:valueCode/@value)"/>
                <xsl:variable name="inTradeName" select="$packaging != '' and $packaging = $normSize
                                                         and tokenize($tradeName, '[^A-Za-z0-9]+') = $normSize"/>
                <line bold="true">
                    <xsl:value-of select="ere:join(($quantity,
                        string-join(($tradeName, $packaging[not($inTradeName)])[. != ''], ' / ')))"/>
                </line>
                <line dosage="true">
                    <xsl:value-of select="$dosage"/>
                </line>
                <line>
                    <xsl:value-of select="ere:join((
                        concat('PZN:', ($medication/fhir:code/fhir:coding[contains(fhir:system/@value, 'pzn')]/fhir:code/@value)[1]),
                        if ($medicationRequest/fhir:substitution/fhir:allowedBoolean/@value = 'false') then 'Kein Austausch' else ''))"/>
                </line>
            </xsl:otherwise>
        </xsl:choose>
    </xsl:template>

    <!-- digital health application (DiGA), not part of the ERP specification -->
    <xsl:template name="deviceRequestLines">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:variable name="deviceRequest" select="ere:resources($bundle)[self::fhir:DeviceRequest][1]"/>
        <line>Digitale Gesundheitsanwendung</line>
        <line bold="true">
            <xsl:value-of select="$deviceRequest/fhir:codeCodeableConcept/fhir:text/@value"/>
        </line>
        <line>
            <xsl:value-of select="concat('PZN:', $deviceRequest/fhir:codeCodeableConcept/fhir:coding/fhir:code/@value)"/>
        </line>
    </xsl:template>

    <!-- prints the lines into an area, chooses the font size and shortens the dosage if needed -->
    <xsl:template name="prescriptionBlock">
        <xsl:param name="bundle" as="element(fhir:bundle)"/>
        <xsl:param name="left" as="xs:double"/>
        <xsl:param name="top" as="xs:double"/>
        <xsl:param name="width" as="xs:double"/>
        <xsl:param name="height" as="xs:double"/>

        <xsl:variable name="smallest" select="$FONT_SIZES[last()]"/>
        <xsl:variable name="smallestChars" select="ere:charsPerLine($width, $smallest)"/>
        <xsl:variable name="smallestLines" select="xs:integer(floor($height div $smallest))"/>

        <xsl:variable name="allLines" as="element(line)*">
            <xsl:choose>
                <xsl:when test="ere:isErp($bundle)">
                    <xsl:call-template name="prescriptionLines">
                        <xsl:with-param name="bundle" select="$bundle"/>
                    </xsl:call-template>
                </xsl:when>
                <xsl:otherwise>
                    <xsl:call-template name="deviceRequestLines">
                        <xsl:with-param name="bundle" select="$bundle"/>
                    </xsl:call-template>
                </xsl:otherwise>
            </xsl:choose>
        </xsl:variable>

        <!-- K6-28: if not all ingredients fit even without the dosage, print as many as possible followed by " +…" -->
        <xsl:variable name="ingredientTotal" select="count(ere:resources($bundle)[self::fhir:Medication][1]/fhir:ingredient)"/>
        <xsl:variable name="lines" as="element(line)*">
            <xsl:choose>
                <xsl:when test="ere:isErp($bundle) and $ingredientTotal gt 1
                                and ere:lines($allLines[not(@dosage)], $smallestChars) gt $smallestLines">
                    <xsl:variable name="candidates" as="element(candidate)*">
                        <xsl:for-each select="reverse(1 to $ingredientTotal - 1)">
                            <candidate>
                                <xsl:call-template name="prescriptionLines">
                                    <xsl:with-param name="bundle" select="$bundle"/>
                                    <xsl:with-param name="ingredientCount" select="."/>
                                </xsl:call-template>
                            </candidate>
                        </xsl:for-each>
                    </xsl:variable>
                    <xsl:sequence select="(($candidates[ere:lines(line[not(@dosage)], $smallestChars) le $smallestLines], $candidates[last()])[1])/line"/>
                </xsl:when>
                <xsl:otherwise>
                    <xsl:sequence select="$allLines"/>
                </xsl:otherwise>
            </xsl:choose>
        </xsl:variable>

        <xsl:variable name="fitting" select="ere:fontSize($lines, $width, $height)"/>
        <xsl:variable name="fontSize" select="if ($fitting gt 0) then $fitting else $smallest"/>
        <xsl:variable name="charsPerLine" select="ere:charsPerLine($width, $fontSize)"/>
        <!-- lines that are left for the dosage if the text does not fit with the smallest font size -->
        <xsl:variable name="dosageLines" select="$smallestLines - ere:lines($lines[not(@dosage)], $smallestChars)"/>

        <fo:block-container absolute-position="fixed" overflow="hidden"
                            left="{$left}pt" top="{$top}pt" width="{$width}pt" height="{$height}pt">
            <xsl:for-each select="$lines[normalize-space(.) != '']">
                <xsl:variable name="text" select="if (@dosage and $fitting = 0)
                                                  then ere:shorten(string(.), $charsPerLine, $dosageLines, string-length(.))
                                                  else string(.)"/>
                <xsl:if test="$text != ''">
                    <fo:block font-size="{$fontSize}pt" line-height="{$fontSize}pt">
                        <xsl:if test="@bold">
                            <xsl:attribute name="font-weight">bold</xsl:attribute>
                        </xsl:if>
                        <xsl:value-of select="ere:breakable($text, $charsPerLine)"/>
                    </fo:block>
                </xsl:if>
            </xsl:for-each>
        </fo:block-container>
    </xsl:template>

    <!-- prints paragraphs into an area with the largest font size that fits, $fallback is used if nothing fits -->
    <xsl:template name="textArea">
        <xsl:param name="paragraphs" as="xs:string*"/>
        <xsl:param name="fallback" as="xs:string*" select="$paragraphs"/>
        <xsl:param name="left" as="xs:double"/>
        <xsl:param name="top" as="xs:double"/>
        <xsl:param name="width" as="xs:double"/>
        <xsl:param name="height" as="xs:double"/>
        <xsl:variable name="fitting" select="ere:fontSize($paragraphs, $width, $height)"/>
        <xsl:variable name="printed" select="if ($fitting gt 0) then $paragraphs else $fallback"/>
        <xsl:variable name="fallbackFitting" select="ere:fontSize($printed, $width, $height)"/>
        <xsl:variable name="fontSize" select="if ($fallbackFitting gt 0) then $fallbackFitting else $FONT_SIZES[last()]"/>
        <fo:block-container absolute-position="fixed" overflow="hidden"
                            left="{$left}pt" top="{$top}pt" width="{$width}pt" height="{$height}pt">
            <xsl:for-each select="$printed[normalize-space(.) != '']">
                <fo:block font-size="{$fontSize}pt" line-height="{$fontSize}pt">
                    <xsl:value-of select="ere:breakable(., ere:charsPerLine($width, $fontSize))"/>
                </fo:block>
            </xsl:for-each>
            <fo:block/>
        </fo:block-container>
    </xsl:template>

    <xsl:template name="dataMatrix">
        <xsl:param name="message" as="xs:string"/>
        <xsl:param name="left" as="xs:double"/>
        <xsl:param name="top" as="xs:double"/>
        <xsl:param name="size" as="xs:string"/>
        <fo:block-container absolute-position="fixed" left="{$left}pt" top="{$top}pt" width="{$size}" height="{$size}">
            <fo:block font-size="0pt" line-height="0pt">
                <fo:instream-foreign-object content-width="{$size}" content-height="{$size}" scaling="uniform">
                    <barcode:barcode message="{$message}">
                        <barcode:datamatrix>
                            <barcode:module-width>0.5mm</barcode:module-width>
                            <barcode:quiet-zone enabled="false">0mm</barcode:quiet-zone>
                            <barcode:shape>force-square</barcode:shape>
                        </barcode:datamatrix>
                    </barcode:barcode>
                </fo:instream-foreign-object>
            </fo:block>
        </fo:block-container>
    </xsl:template>

    <!-- ======================================================================================== -->
    <!-- one printout with up to four prescriptions of one insurant                               -->
    <!-- ======================================================================================== -->

    <xsl:template name="printout">
        <xsl:param name="bundles" as="element(fhir:bundle)+"/>
        <xsl:variable name="first" select="$bundles[1]"/>
        <xsl:variable name="patient" select="ere:resources($first)[self::fhir:Patient][1]"/>
        <xsl:variable name="request" select="ere:resources($first)[self::fhir:MedicationRequest or self::fhir:DeviceRequest][1]"/>
        <xsl:variable name="composition" select="ere:resources($first)[self::fhir:Composition][1]"/>
        <!-- P6-25: the prescribing person and the institution the prescription was issued in -->
        <xsl:variable name="practitioner" select="(
            ere:resolve($first, $request/fhir:requester/fhir:reference/@value)[self::fhir:Practitioner],
            (for $reference in $composition/fhir:author/fhir:reference/@value return ere:resolve($first, $reference))[self::fhir:Practitioner],
            ere:resources($first)[self::fhir:Practitioner])[1]"/>
        <xsl:variable name="organization" select="(
            ere:resolve($first, $composition/fhir:custodian/fhir:reference/@value)[self::fhir:Organization],
            ere:resources($first)[self::fhir:Organization])[1]"/>
        <xsl:variable name="phone" select="string(($organization/fhir:telecom[fhir:system/@value = 'phone']/fhir:value/@value)[1])"/>
        <xsl:variable name="email" select="string(($organization/fhir:telecom[fhir:system/@value = 'email']/fhir:value/@value)[1])"/>

        <fo:page-sequence master-reference="{$paperFormat}" force-page-count="no-force">
            <fo:flow flow-name="xsl-region-body">
                <!-- fixed texts and frames of the KBV template -->
                <fo:block-container absolute-position="fixed" left="0pt" top="0pt" width="595.276pt" height="419.528pt">
                    <fo:block font-size="0pt" line-height="0pt">
                        <fo:external-graphic src="classpath:/fop/img/patientenausdruck-vorlage-07-2026.svg"
                                             content-width="595.276pt" content-height="419.528pt"/>
                    </fo:block>
                </fo:block-container>

                <!-- P6-243: "Ausdruck zur Einlösung Ihrer Verordnung:" is part of the template -->
                <fo:block-container absolute-position="fixed" left="268.9pt" top="17.3pt" width="150pt" height="14pt">
                    <fo:block font-family="Liberation Sans" font-weight="bold" font-size="12pt" line-height="14pt">E-Rezept</fo:block>
                </fo:block-container>

                <!-- P6-24 für -->
                <xsl:call-template name="textArea">
                    <xsl:with-param name="paragraphs" select="ere:fullName($patient/fhir:name[1])"/>
                    <xsl:with-param name="fallback" select="ere:shortName($patient/fhir:name[1])"/>
                    <xsl:with-param name="left" select="32.6"/>
                    <xsl:with-param name="top" select="53.3"/>
                    <xsl:with-param name="width" select="267"/>
                    <xsl:with-param name="height" select="37"/>
                </xsl:call-template>
                <!-- P6-241 geboren am -->
                <xsl:call-template name="textArea">
                    <xsl:with-param name="paragraphs" select="ere:date($patient/fhir:birthDate/@value)"/>
                    <xsl:with-param name="left" select="306.2"/>
                    <xsl:with-param name="top" select="53.3"/>
                    <xsl:with-param name="width" select="116"/>
                    <xsl:with-param name="height" select="13"/>
                </xsl:call-template>
                <!-- P6-242 Versichertennummer -->
                <xsl:call-template name="textArea">
                    <xsl:with-param name="paragraphs" select="ere:insurantId($first)"/>
                    <xsl:with-param name="left" select="306.2"/>
                    <xsl:with-param name="top" select="77.3"/>
                    <xsl:with-param name="width" select="116"/>
                    <xsl:with-param name="height" select="13"/>
                </xsl:call-template>
                <!-- P6-25 ausgestellt von: name, institution, phone, e-mail in up to five lines -->
                <xsl:call-template name="textArea">
                    <xsl:with-param name="paragraphs" select="(ere:fullName($practitioner/fhir:name[1]), string($organization/fhir:name/@value), $phone, $email)"/>
                    <xsl:with-param name="fallback" select="(ere:shortName($practitioner/fhir:name[1]), $phone)"/>
                    <xsl:with-param name="left" select="32.6"/>
                    <xsl:with-param name="top" select="113.3"/>
                    <xsl:with-param name="width" select="267"/>
                    <xsl:with-param name="height" select="60"/>
                </xsl:call-template>
                <!-- P6-26 ausgestellt am: the most recent date of the printed prescriptions -->
                <xsl:call-template name="textArea">
                    <xsl:with-param name="paragraphs" select="ere:date(max(for $bundle in $bundles return ere:authoredOn($bundle)))"/>
                    <xsl:with-param name="left" select="306.2"/>
                    <xsl:with-param name="top" select="113.3"/>
                    <xsl:with-param name="width" select="116"/>
                    <xsl:with-param name="height" select="13"/>
                </xsl:call-template>

                <!-- P6-311 Sammelcode with exactly the tokens of the prescriptions printed below, 4.4 cm x 4.4 cm -->
                <xsl:call-template name="dataMatrix">
                    <xsl:with-param name="message" select="ere:token($bundles)"/>
                    <xsl:with-param name="left" select="444.5"/>
                    <xsl:with-param name="top" select="42.5"/>
                    <xsl:with-param name="size" select="'44mm'"/>
                </xsl:call-template>

                <!-- P6-27 ... P6-31: up to four prescriptions, top left, top right, bottom left, bottom right -->
                <xsl:for-each select="$bundles">
                    <xsl:variable name="right" select="position() mod 2 = 0"/>
                    <xsl:variable name="bottom" select="position() gt 2"/>
                    <!-- P6-31 2D code of one prescription, 2 cm x 2 cm -->
                    <xsl:call-template name="dataMatrix">
                        <xsl:with-param name="message" select="ere:token(.)"/>
                        <xsl:with-param name="left" select="if ($right) then 305.9 else 29.1"/>
                        <xsl:with-param name="top" select="if ($bottom) then 315.6 else 219.5"/>
                        <xsl:with-param name="size" select="'20mm'"/>
                    </xsl:call-template>
                    <xsl:call-template name="prescriptionBlock">
                        <xsl:with-param name="bundle" select="."/>
                        <xsl:with-param name="left" select="if ($right) then 369.7 else 94.3"/>
                        <xsl:with-param name="top" select="if ($bottom) then 313.5 else 217.4"/>
                        <xsl:with-param name="width" select="if ($right) then 196 else 202"/>
                        <!-- the information box of the template is below the block at the bottom right -->
                        <xsl:with-param name="height" select="if ($bottom and $right) then 72 else if ($bottom) then 90 else 92"/>
                    </xsl:call-template>
                </xsl:for-each>
            </fo:flow>
        </fo:page-sequence>
    </xsl:template>

    <xsl:template match="fhir:root">
        <fo:root font-family="Courier, Liberation Sans" font-size="12pt" text-align="left"
                 line-height="12pt" font-selection-strategy="character-by-character"
                 line-height-shift-adjustment="disregard-shifts" writing-mode="lr-tb"
                 language="DE" hyphenate="false">
            <fo:layout-master-set>
                <fo:simple-page-master master-name="A5" page-width="595.276pt" page-height="419.528pt" margin="0pt">
                    <fo:region-body margin="0pt"/>
                </fo:simple-page-master>
                <!-- the printout keeps its A5 size, it is not scaled to the sheet -->
                <fo:simple-page-master master-name="A4" page-width="595.276pt" page-height="841.89pt" margin="0pt">
                    <fo:region-body margin="0pt"/>
                </fo:simple-page-master>
            </fo:layout-master-set>
            <fo:declarations>
                <x:xmpmeta xmlns:x="adobe:ns:meta/">
                    <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                        <rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/" rdf:about="">
                            <dc:title>E-Rezept</dc:title>
                            <dc:description></dc:description>
                        </rdf:Description>
                        <rdf:Description xmlns:pdf="http://ns.adobe.com/pdf/1.3/" rdf:about=""/>
                        <rdf:Description xmlns:xmp="http://ns.adobe.com/xap/1.0/" rdf:about="">
                            <xmp:CreatorTool>ere.health</xmp:CreatorTool>
                        </rdf:Description>
                    </rdf:RDF>
                </x:xmpmeta>
                <pdf:embedded-file filename="Bundles.xml" description="Embedded Bundles XML">
                    <xsl:attribute name="src">url(<xsl:value-of select="$bundleFileUrl"/>)</xsl:attribute>
                </pdf:embedded-file>
            </fo:declarations>

            <xsl:variable name="all" select="fhir:bundle"/>
            <!-- P6-221: the parts of a multiple prescription are printed together in ascending order.
                 Multiple prescriptions come first so that they start at the top left of a printout. -->
            <xsl:variable name="sorted" as="element(fhir:bundle)*">
                <xsl:perform-sort select="$all">
                    <xsl:sort select="if (ere:multiplePrescriptionKey(.) = '') then 1 else 0" data-type="number"/>
                    <xsl:sort select="if (ere:multiplePrescriptionKey(.) = '') then 0
                                      else min(for $key in ere:multiplePrescriptionKey(.), $other in $all[ere:multiplePrescriptionKey(.) = $key]
                                               return count($other/preceding-sibling::fhir:bundle))" data-type="number"/>
                    <xsl:sort select="ere:multiplePrescriptionPart(.)" data-type="number"/>
                </xsl:perform-sort>
            </xsl:variable>
            <xsl:for-each-group select="$sorted" group-by="ere:patientKey(.)">
                <xsl:for-each-group select="current-group()" group-adjacent="(position() - 1) idiv $PRESCRIPTIONS_PER_PRINTOUT">
                    <xsl:call-template name="printout">
                        <xsl:with-param name="bundles" select="current-group()"/>
                    </xsl:call-template>
                </xsl:for-each-group>
            </xsl:for-each-group>
        </fo:root>
    </xsl:template>
</xsl:stylesheet>

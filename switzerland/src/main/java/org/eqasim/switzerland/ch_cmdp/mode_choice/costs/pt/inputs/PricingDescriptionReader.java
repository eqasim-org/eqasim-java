package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs;

import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.DefaultDistanceBasedCalculator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.DistanceFares;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.OdFares;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.OperatorFares;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.PtStageCostCalculator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.SBBPtStageCostCalculator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.SwissPtStageCostCalculator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.ZoneBasedPricing;


/**
 * Reads pricingDescription.xml: the default price by distance, the SBB tariff, the zone networks (authority), and the
 * fares by operator (operatorFare), by distance (distanceFare) and the fare classes by origin and destination
 * (odFares), as Pricing._read_description and DistanceFares.read, OdFares.read_classes in eqasim-switzerland.
 */
public class PricingDescriptionReader {
    private static final Logger LOG = LogManager.getLogger(PricingDescriptionReader.class);

    public record AuthorityState(boolean inAuthority,
                             boolean inCentralZoneBasedAuthority) {}

    public static SwissPtStageCostCalculator readPriceDescription(File xmlFile) throws Exception {
        return readPriceDescription(xmlFile.toURI().toURL());
    }

    /** The fares of a pricing description, also from inside a jar (a resource). */
    public static SwissPtStageCostCalculator readPriceDescription(URL xmlUrl) throws Exception {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        SAXParser parser = factory.newSAXParser();
        XMLReader reader = parser.getXMLReader();

        final DefaultDistanceBasedCalculator defaultPricing = new DefaultDistanceBasedCalculator();
        final SBBPtStageCostCalculator sbbPricing = new SBBPtStageCostCalculator();
        final Map<String, ZoneBasedPricing> authorities = new HashMap<>();
        final List<OperatorFares.OperatorFare> operatorFares = new ArrayList<>();
        final List<DistanceFares.DistanceFare> distanceFares = new ArrayList<>();
        final Map<String, OdFares.LineClasses> odClasses = new LinkedHashMap<>();

        reader.setContentHandler(new DefaultHandler() {
            private boolean inDefault = false;
            private boolean inSBB = false;
            private boolean inAuthority = false;
            private boolean inCentralZoneBasedAuthority = false;
            private List<double[]> distancePriceBuffer = null;
            private ZoneBasedPricing authorityPricing = null;
            // the operatorFare, distanceFare or odFares being read, as its attributes and those of its children
            private String fareElement = null;
            private Map<String, String> fare = null;
            private Map<String, OdFares.OdFare> odLine = null;

            @Override
            public void startElement(String uri, String localName, String qName, Attributes attributes) {
                if (fareElement != null || qName.equals("operatorFare") || qName.equals("distanceFare") || qName.equals("odFares")) {
                    readFareElement(qName, attributes);
                    return;
                }
                inDefault   = readDefaultPricingDescription(uri, localName, qName, attributes, inDefault, defaultPricing);
                inSBB       = readSbbPricingDescription(uri, localName, qName, attributes, inSBB, sbbPricing);
                AuthorityState authState = readAuthority(uri, localName, qName, attributes, inAuthority, inCentralZoneBasedAuthority);
                inAuthority = authState.inAuthority;
                inCentralZoneBasedAuthority = authState.inCentralZoneBasedAuthority;
            }

            /**
             * The elements of an operatorFare, a distanceFare or an odFares (see OperatorFares, DistanceFares, OdFares):
             * their attributes as "element.attribute", those of the element itself as "attribute".
             */
            private void readFareElement(String qName, Attributes attributes) {
                if (fareElement == null) {
                    fareElement = qName;
                    fare = new HashMap<>();
                    odLine = new LinkedHashMap<>();
                    for (int i = 0; i < attributes.getLength(); i++) {
                        fare.put(attributes.getQName(i), attributes.getValue(i));
                    }
                    return;
                }
                if (fareElement.equals("odFares") && qName.equals("fareClass")) {
                    String child = attributes.getValue("childPrice");
                    String ticket = attributes.getValue("ticket");
                    String id = attributes.getValue("id");
                    odLine.put(id, new OdFares.OdFare(id, ticket != null ? ticket : fare.get("ticket"),
                            Double.parseDouble(attributes.getValue("price")),
                            child == null || child.isBlank() ? Double.NaN : Double.parseDouble(child)));
                    return;
                }
                for (int i = 0; i < attributes.getLength(); i++) {
                    fare.put(qName + "." + attributes.getQName(i), attributes.getValue(i));
                }
            }

            private void endFareElement() {
                switch (fareElement) {
                    case "operatorFare" -> operatorFares.add(new OperatorFares.OperatorFare(fare.get("name"),
                            names(fare.get("appliesTo.agencies")), pattern(fare.get("appliesTo.routes")),
                            Double.parseDouble(fare.get("tariffKmFactor.value"))));
                    case "distanceFare" -> {
                        String name = fare.get("name");
                        String box = fare.get("appliesTo.box");
                        String ticket = fare.get("ticket");
                        distanceFares.add(new DistanceFares.DistanceFare(name, ticket != null ? ticket : name,
                                Double.parseDouble(fare.get("flatRatePrice.value")),
                                Double.parseDouble(fare.get("pricePerKM.value")),
                                number(fare.get("power2Factor.value"), 0.0),
                                number(fare.get("maximumDistance.value"), Double.POSITIVE_INFINITY),
                                pattern(fare.get("appliesTo.routes")), fare.get("appliesTo.mode"),
                                names(fare.get("appliesTo.agencies")),
                                box == null || box.isBlank() ? null
                                        : Arrays.stream(box.split(",")).map(String::trim).mapToDouble(Double::parseDouble).toArray(),
                                (int) number(fare.get("childPrice.age_max"), -1),
                                number(fare.get("childPrice.factor"), 1.0)));
                    }
                    case "odFares" -> odClasses.put(fare.get("line"), new OdFares.LineClasses(
                            (int) number(fare.get("childAgeMax"), -1), Map.copyOf(odLine)));
                    default -> throw new IllegalStateException(fareElement);
                }
                fareElement = null;
                fare = null;
                odLine = null;
            }

            @Override
            public void endElement(String uri, String localName, String qName) {
                if (fareElement != null) {
                    if (qName.equals(fareElement)) {
                        endFareElement();
                    }
                    return;
                }
                if (qName.equals("distanceBasedDefault")) {
                    inDefault = false;
                    //System.out.println("    Parsed default pricing");
                }
                if (qName.equals("sbb")) {
                    inSBB = false;
                    //System.out.println("    Parsed SBB");
                }
                if (qName.equals("authority")) {
                    inAuthority = false;
                    inCentralZoneBasedAuthority = false;
                    if (authorityPricing == null) {
                        throw new IllegalStateException("An authority of the pricing description has no name");
                    }
                    authorityPricing.checkPrices();
                    authorities.put(authorityPricing.getAuthority(), authorityPricing);
                    //System.out.println("    Parsed authority: " + authorityPricing.getAuthority());
                    authorityPricing = null;
                }
            }


            private boolean readSbbPricingDescription(String uri, String localName, String qName, Attributes attributes, boolean inSBB, SBBPtStageCostCalculator sbbPricing){
                if (qName.equals("sbb")){
                    inSBB = true;
                }

                if (inSBB){
                    switch (qName) {
                        case "minimumPrice":
                            sbbPricing.setMinimumPrice(Double.parseDouble(attributes.getValue("value")));
                            break;
                        case "minimumPriceHalbtax":
                            sbbPricing.setMinimumPriceHalbtax(Double.parseDouble(attributes.getValue("value")));
                            break;
                        case "priceByKMByDistanceBin":
                            boolean isFirst = "true".equals(attributes.getValue("first"));
                            boolean isLast  = "true".equals(attributes.getValue("last"));

                            if (isFirst) {
                                distancePriceBuffer = new ArrayList<>();
                            }

                            if (distancePriceBuffer == null) {
                                throw new IllegalStateException("Encountered distance bin before first=true");
                            }
                            double min   = Double.parseDouble(attributes.getValue("distance_min"));
                            double max   = Double.parseDouble(attributes.getValue("distance_max"));
                            double price = Double.parseDouble(attributes.getValue("priceByKM"));
                            distancePriceBuffer.add(new double[]{min, max, price});

                            if (isLast) {
                                sbbPricing.setDistancePrices(distancePriceBuffer.toArray(new double[distancePriceBuffer.size()][3]));
                                distancePriceBuffer = null;
                            }
                    }
                }

                return inSBB;
            }


            private boolean readDefaultPricingDescription(String uri, String localName, String qName, Attributes attributes, boolean inDefault, DefaultDistanceBasedCalculator defaultPricing){
                if (qName.equals("distanceBasedDefault")){
                            inDefault = true;

                        }

                if (inDefault){
                    switch (qName) {
                        case "flatRatePrice":
                            defaultPricing.setFlatRatePrice(Double.parseDouble(attributes.getValue("value")));
                            break;
                        case "pricePerKM":
                            defaultPricing.setPricePerKM(Double.parseDouble(attributes.getValue("value")));
                            break;
                        case "power2Factor":
                            defaultPricing.setPower2Term(Double.parseDouble(attributes.getValue("value")));
                            break;
                    
                        default:
                            break;
                    }
                }
                return inDefault;
            }    


            @SuppressWarnings("null")
            private AuthorityState readAuthority(String uri, String localName, String qName, Attributes attributes, boolean inAuthority, boolean inCentralZoneBasedAuthority){
                if (qName.equals("authority") && !inAuthority){
                    inAuthority = true;
                }

                if (inAuthority){
                    // Each case ends with a break: an element of the other kind of network is ignored.
                    boolean halbtax = "true".equals(attributes.getValue("halbtax"));
                    switch (qName){
                        case "name":
                            authorityPricing = new ZoneBasedPricing(attributes.getValue("value"));
                            authorityPricing.setDefaultCalculator(defaultPricing);
                            break;
                        case "zonalBased":
                            inCentralZoneBasedAuthority = "centerbased".equals(attributes.getValue("value"));
                            break;
                        case "priceListByZone":
                            if (!inCentralZoneBasedAuthority){
                                String pricesAttr    = attributes.getValue("prices");
                                double[] prices      = Arrays.stream(pricesAttr.split(",")).map(String::trim).mapToDouble(Double::parseDouble).toArray();
                                String ageRange      = attributes.getValue("age_range");
                                if (ageRange != null){
                                    // the prices of some ages (age_range="6_15"), on the tickets within some zones if
                                    // zones is given (zones="A, B")
                                    String[] ages = ageRange.split("_");
                                    String zonesAttr = attributes.getValue("zones");
                                    Set<String> zones = zonesAttr == null ? null
                                        : Arrays.stream(zonesAttr.split(",")).map(String::trim).collect(Collectors.toSet());
                                    authorityPricing.addAgePriceList(new ZoneBasedPricing.AgePriceList(
                                        Integer.parseInt(ages[0].trim()), Integer.parseInt(ages[1].trim()), prices, zones));
                                }
                                else if (halbtax){
                                    authorityPricing.setHalbTaxPriceList(prices);
                                }
                                else{
                                    authorityPricing.setFullPriceList(prices);
                                }
                            }
                            break;
                        case "zonesCountingAsTwo":
                            if (!inCentralZoneBasedAuthority){
                                String zones = attributes.getValue("zones");
                                Set<String> parsedZones = Arrays.stream(zones.split(",")).map(String::trim).collect(Collectors.toSet());
                                authorityPricing.setDoubleCountingZones(parsedZones);
                            }
                            break;
                        case "centerZoneID":
                            if (inCentralZoneBasedAuthority){
                                authorityPricing.setCenterZoneID(attributes.getValue("zone"));
                            }
                            break;
                        case "priceCenterZone":
                            // the full price, and the half-fare one (halbtax="true"); without one of them, the other
                            if (inCentralZoneBasedAuthority){
                                double price = Double.parseDouble(attributes.getValue("price"));
                                if (halbtax) authorityPricing.setPriceInCenterZoneHalbtax(price);
                                else authorityPricing.setPriceInCenterZone(price);
                            }
                            break;
                        case "priceAdditionalZone":
                            if (inCentralZoneBasedAuthority){
                                double price = Double.parseDouble(attributes.getValue("price"));
                                if (halbtax) authorityPricing.setPriceInAdditionalZoneHalbtax(price);
                                else authorityPricing.setPriceInAdditionalZone(price);
                            }
                            break;
                        case "targetedPricing":
                            double discount  = Double.parseDouble(attributes.getValue("discount"));
                            String age_range = attributes.getValue("age_range");
                            if (age_range != null && age_range.contains("_")) {
                                String[] parts = age_range.split("_");
                                if (parts.length == 2) {
                                    try {
                                        int min_age = Integer.parseInt(parts[0].trim());
                                        int max_age = Integer.parseInt(parts[1].trim());
                                        authorityPricing.setAgeSpecificDiscount(min_age, max_age, discount);
                                    } catch (NumberFormatException e) {
                                        System.err.println("Invalid age range format: " + age_range);
                                    }
                                }
                            }
                            break;
                        default:
                            break;
                    }
                }

                return new AuthorityState(inAuthority, inCentralZoneBasedAuthority);
            }
        });

        reader.parse(xmlUrl.toString());

        Map<String, PtStageCostCalculator> calculators = new HashMap<>();
        calculators.put("SBB", sbbPricing);
        calculators.put("None", defaultPricing);

        for (Map.Entry<String, ZoneBasedPricing> entry : authorities.entrySet()){
            String authority = entry.getKey();
            ZoneBasedPricing pricing = entry.getValue();
            calculators.put(authority, pricing);
        }

        SwissPtStageCostCalculator newSwissPtStageCostCalculator = new SwissPtStageCostCalculator(calculators);

        // the fares by operator, by distance and the classes of the fares by origin and destination (their stops and
        // pairs are read from od_stops.csv and od_fares.csv: SwissPtPricingInputs)
        defaultPricing.setOperatorFares(new OperatorFares(operatorFares), sbbPricing);
        newSwissPtStageCostCalculator.setDistanceFares(distanceFares.isEmpty() ? null : new DistanceFares(distanceFares));
        newSwissPtStageCostCalculator.setOdFareClasses(odClasses);
        if (!operatorFares.isEmpty() || !distanceFares.isEmpty() || !odClasses.isEmpty()) {
            LOG.info("Pricing description: {} operator fares, {} fares by distance ({}), {} lines priced by origin and destination",
                    operatorFares.size(), distanceFares.size(),
                    distanceFares.stream().map(DistanceFares.DistanceFare::name).collect(Collectors.joining(", ")), odClasses.size());
        }

        return newSwissPtStageCostCalculator;
    }

    /** The names of a list separated by ";" (the agencies of appliesTo), without the empty ones. */
    private static Set<String> names(String text) {
        return text == null ? Set.of()
                : Arrays.stream(text.split(";")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /** The regular expression of a text (the routes of appliesTo), or null if none. */
    private static Pattern pattern(String text) {
        return text == null || text.isEmpty() ? null : Pattern.compile(text);
    }

    private static double number(String text, double otherwise) {
        return text == null || text.isBlank() ? otherwise : Double.parseDouble(text.trim());
    }
}

package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** An SBC service row, in the order of the plan format v2 service list (design section 5). */
public enum Service {
  /** Primary care visit to treat an injury or illness. */
  PRIMARY_CARE("primary_care"),
  /** Specialist visit. */
  SPECIALIST("specialist"),
  /** Preventive care, screening or immunization. */
  PREVENTIVE("preventive"),
  /** Diagnostic test such as an x-ray or blood work. */
  DIAGNOSTIC_TEST("diagnostic_test"),
  /** Imaging such as a CT, PET or MRI scan. */
  IMAGING("imaging"),
  /** Generic drugs. */
  GENERIC_RX("generic_rx"),
  /** Preferred brand drugs. */
  PREFERRED_BRAND_RX("preferred_brand_rx"),
  /** Non-preferred brand drugs. */
  NON_PREFERRED_BRAND_RX("non_preferred_brand_rx"),
  /** Specialty drugs. */
  SPECIALTY_RX("specialty_rx"),
  /** Outpatient surgery facility fee. */
  OUTPATIENT_FACILITY("outpatient_facility"),
  /** Outpatient surgery physician or surgeon fees. */
  OUTPATIENT_PHYSICIAN("outpatient_physician"),
  /** Emergency room care, or its facility fee when the SBC splits the row. */
  ER_FACILITY("er_facility"),
  /** Emergency room physician fee, when the SBC prints it as its own row. */
  ER_PHYSICIAN("er_physician"),
  /** Emergency medical transportation. */
  EMERGENCY_TRANSPORT("emergency_transport"),
  /** Urgent care. */
  URGENT_CARE("urgent_care"),
  /** Hospital stay facility fee. */
  HOSPITAL_FACILITY("hospital_facility"),
  /** Hospital stay physician or surgeon fees. */
  HOSPITAL_PHYSICIAN("hospital_physician"),
  /** Outpatient mental health, behavioral health or substance use services. */
  MENTAL_HEALTH_OUTPATIENT("mental_health_outpatient"),
  /** Inpatient mental health, behavioral health or substance use services. */
  MENTAL_HEALTH_INPATIENT("mental_health_inpatient"),
  /** Prenatal and postnatal office visits. */
  PRENATAL_POSTNATAL_OFFICE("prenatal_postnatal_office"),
  /** Childbirth and delivery professional services. */
  CHILDBIRTH_PROFESSIONAL("childbirth_professional"),
  /** Childbirth and delivery facility services. */
  CHILDBIRTH_FACILITY("childbirth_facility"),
  /** Home health care. */
  HOME_HEALTH("home_health"),
  /** Rehabilitation services. */
  REHABILITATION("rehabilitation"),
  /** Habilitation services. */
  HABILITATION("habilitation"),
  /** Skilled nursing care. */
  SKILLED_NURSING("skilled_nursing"),
  /** Durable medical equipment. */
  DURABLE_MEDICAL_EQUIPMENT("durable_medical_equipment"),
  /** Hospice services. */
  HOSPICE("hospice"),
  /** Children's eye exam on a medical plan. */
  CHILD_EYE_EXAM("child_eye_exam"),
  /** Children's glasses on a medical plan. */
  CHILD_GLASSES("child_glasses"),
  /** Children's dental check-up on a medical plan. */
  CHILD_DENTAL_CHECKUP("child_dental_checkup"),
  /** Preventive dental care on a dental plan. */
  DENTAL_PREVENTIVE("dental_preventive"),
  /** Basic dental services on a dental plan. */
  DENTAL_BASIC("dental_basic"),
  /** Major dental services on a dental plan. */
  DENTAL_MAJOR("dental_major"),
  /** Eye exam on a vision plan. */
  VISION_EXAM("vision_exam"),
  /** Glasses or contact lenses on a vision plan. */
  VISION_LENSES("vision_lenses");

  private static final Map<String, Service> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(Service::code, Function.identity()));

  private final String code;

  Service(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<Service> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }

  /** Returns true for the four drug services, which may have separate pharmacy limits. */
  public boolean isPharmacy() {
    return switch (this) {
      case GENERIC_RX, PREFERRED_BRAND_RX, NON_PREFERRED_BRAND_RX, SPECIALTY_RX -> true;
      default -> false;
    };
  }
}
